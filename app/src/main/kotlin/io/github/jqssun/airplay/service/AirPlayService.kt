package io.github.jqssun.airplay.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import android.view.KeyEvent
import android.view.Surface
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.os.ConfigurationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.media.app.NotificationCompat as MediaNotificationCompat
import io.github.jqssun.airplay.MainActivity
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.deviceName
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.Telemetry
import io.github.jqssun.airplay.changes
import io.github.jqssun.airplay.get
import io.github.jqssun.airplay.hasLocalNetwork
import io.github.jqssun.airplay.observe
import io.github.jqssun.airplay.realDisplaySize
import io.github.jqssun.airplay.audio.DacpController
import io.github.jqssun.airplay.audio.DacpPlayer
import io.github.jqssun.airplay.audio.DmapParser
import io.github.jqssun.airplay.audio.TrackInfo
import io.github.jqssun.airplay.audio.VolumeBroadcast
import io.github.jqssun.airplay.bridge.LogListener
import io.github.jqssun.airplay.bridge.NativeBridge
import io.github.jqssun.airplay.bridge.RaopCallbackHandler
import io.github.jqssun.airplay.discovery.MdnsService
import io.github.jqssun.airplay.discovery.NsdServiceManager
import io.github.jqssun.airplay.discovery.UsbMdnsAdvertiser
import io.github.jqssun.airplay.BuildConfig
import io.github.jqssun.airplay.download.VideoDownloader
import io.github.jqssun.airplay.renderer.AirPlayVideoPlayer
import io.github.jqssun.airplay.renderer.AudioRenderer
import io.github.jqssun.airplay.renderer.VideoRenderer
import io.github.jqssun.airplay.viewmodel.DebugInfo
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VideoPlaybackInfo(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playing: Boolean = true,
    val speed: Float = 1f,
    val skipSilence: Boolean = false,
    val buffering: Boolean = false,
)

class AirPlayService : LifecycleService(), RaopCallbackHandler, LogListener {

    private var nativeHandle = 0L
    private var nsdManager: NsdServiceManager? = null
    private var usbAdvertiser: UsbMdnsAdvertiser? = null
    private var wakeLock: PowerManager.WakeLock? = null
    /** Android uses the low-latency mode only while the app is on the screen. Before 14 the old mode works behind it, for music. */
    private val _wifiLocks by lazy {
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        buildList {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) add(WifiManager.WIFI_MODE_FULL_HIGH_PERF)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
        }.map { wifi.createWifiLock(it, "airplay:session").apply { setReferenceCounted(false) } }
    }
    private var foregroundStarted = false
    private var lastOrientation = Configuration.ORIENTATION_UNDEFINED

    val videoRenderer = VideoRenderer(this)
    val audioRenderer = AudioRenderer()
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val airPlayVideoPlayer by lazy { AirPlayVideoPlayer(this) }
    // Google Play lists saving videos as a violation: its build has no downloader
    val videoDownloader by lazy { if (BuildConfig.PLAY) null else VideoDownloader(this) }

    // hls urls point at the native httpd, valid only while the session lives
    private val _videoLocation = MutableStateFlow<String?>(null)
    val videoLocation = _videoLocation.asStateFlow()

    private val prefs: SharedPreferences by lazy {
        getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
    }
    private val _serverState = MutableStateFlow(ServerState.STOPPED)
    val serverState = _serverState.asStateFlow()

    private val _connectionCount = MutableStateFlow(0)
    val connectionCount = _connectionCount.asStateFlow()

    private var _sessionId = 0L
    private val _sessionOpen = AtomicBoolean()
    val sessionOpen get() = _sessionOpen.get()
    // the last sender left and the session waits for [_sessionOver]
    private val _sessionLeft = AtomicBoolean()
    /** The app is on the screen, also as a small window. */
    var screenShown = false
    // a video of a session that is already open: the app opens again when the video has a picture
    private var _openForPicture = false
    @Volatile private var _shuttingDown = false
    private val _endedSession = MutableStateFlow(0L)
    val endedSession = _endedSession.asStateFlow()

    private val _videoAspect = MutableStateFlow(16f / 9f)
    val videoAspect = _videoAspect.asStateFlow()

    private val _videoResolution = MutableStateFlow("")
    val videoResolution = _videoResolution.asStateFlow()

    private val _audioOnly = MutableStateFlow(false)
    val audioOnly = _audioOnly.asStateFlow()

    private val _videoPlaybackActive = MutableStateFlow(false)
    val videoPlaybackActive = _videoPlaybackActive.asStateFlow()

    private val _videoPlaybackInfo = MutableStateFlow(VideoPlaybackInfo())
    val videoPlaybackInfo = _videoPlaybackInfo.asStateFlow()

    // bumped per /play so the ui resets transport state on back-to-back plays too
    private val _videoPlaySeq = MutableStateFlow(0L)
    val videoPlaySeq = _videoPlaySeq.asStateFlow()

    private val _videoPlaybackAspect = MutableStateFlow(16f / 9f)
    val videoPlaybackAspect = _videoPlaybackAspect.asStateFlow()

    private val _videoPlaybackSize = MutableStateFlow<Pair<Int, Int>?>(null)
    val videoPlaybackSize = _videoPlaybackSize.asStateFlow()

    // container/manifest metadata
    private val _videoTitle = MutableStateFlow("")
    val videoTitle = _videoTitle.asStateFlow()

    /** An AirPlay Video stream without a picture, such as music from Plex: the screens show it as music. */
    private val _soundOnly = MutableStateFlow(false)
    val soundOnly = _soundOnly.asStateFlow()

    // recent /playback-info polls with no playback = pending video; polls start ~1s before /play
    @Volatile private var _lastVideoPollAt = 0L
    @Volatile private var _videoPollSuppressed = false

    fun videoSessionPending(): Boolean =
        !_videoPlaybackActive.value && !_audioOnly.value && !_mirroringActive.value &&
            !_videoPollSuppressed &&
            SystemClock.elapsedRealtime() - _lastVideoPollAt < VIDEO_POLL_PENDING_TIMEOUT_MS

    // set once mirroring reports a real size; stops with session
    private val _mirroringActive = MutableStateFlow(false)
    val mirroringActive = _mirroringActive.asStateFlow()

    private val _trackInfo = MutableStateFlow(TrackInfo())
    val trackInfo = _trackInfo.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs = _durationMs.asStateFlow()

    private val _playing = MutableStateFlow(true)
    val playing = _playing.asStateFlow()

    @Volatile private var _progressBaseMs = 0L
    @Volatile private var _progressBaseTime = 0L
    @Volatile private var _pausedAt = 0L
    @Volatile private var _pausedByFlush = false

    fun currentPositionMs(): Long {
        if (_progressBaseTime == 0L || !_playing.value) return _positionMs.value
        val elapsed = SystemClock.elapsedRealtime() - _progressBaseTime
        return (_progressBaseMs + elapsed).coerceIn(0, _durationMs.value)
    }

    var dacpController: DacpController? = null
        private set
    lateinit var dacpPlayer: DacpPlayer
        private set
    private val _mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var _coverArtBytes: ByteArray? = null
    @Volatile private var _coverArtAt = 0L
    private var mediaSession: MediaSessionCompat? = null
    private var mediaReceiver: BroadcastReceiver? = null
    private var volumeReceiver: BroadcastReceiver? = null
    @Volatile private var _syncClientVol = Prefs.SYNC_CLIENT_VOLUME.def
    private var _pendingServerVolEchoes = 0
    // senders park volume at -30 as route closes
    private var _serverPreZeroIdx = -1
    @Volatile private var _clientVol: Float? = null
    private var _clientVolTarget = -1f
    private var _clientVolHint = 0
    private var _clientVolDir = 0
    private var _clientVolSteps = 0
    private val _clientVolTimeout = Runnable { _clientVolDriveEnd() }

    var logCallback: ((String) -> Unit)? = null

    @Volatile private var _lastPin: String? = null
    var pinCallback: ((String?) -> Unit)? = null
        set(value) {
            field = value
            value?.invoke(_lastPin)
        }

    private val _question = MutableStateFlow<SenderQuestion?>(null)
    /** A new sender that waits for [answerSender]. */
    val question = _question.asStateFlow()

    private fun log(msg: String) {
        Log.i(TAG, msg)
        logCallback?.invoke(msg)
    }

    override fun onLog(msg: String) {
        logCallback?.invoke(msg)
    }

    inner class LocalBinder : Binder() {
        val service: AirPlayService
            get() = this@AirPlayService
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return LocalBinder()
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        dacpController = DacpController(this)
        dacpPlayer = DacpPlayer(
            mainLooper,
            dacp = { dacpController },
            snapshot = {
                DacpPlayer.Snapshot(
                    track = _trackInfo.value,
                    artworkData = _coverArtBytes,
                    durationMs = _durationMs.value,
                    playing = _playing.value,
                    active = (_audioOnly.value || _soundOnly.value) && _connectionCount.value > 0,
                )
            },
            positionMs = ::currentPositionMs,
            setPlaying = ::_setPlaying,
            playLocally = ::_playLocally,
        )
        mediaSession = MediaSessionCompat(this, "AirPlay").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    if (_videoPlaybackActive.value) {
                        airPlayVideoPlayer.setPlaying(true)
                        return
                    }
                    _setPlaying(true)
                    dacpController?.play()
                }
                override fun onPause() {
                    if (_videoPlaybackActive.value) {
                        airPlayVideoPlayer.setPlaying(false)
                        return
                    }
                    _setPlaying(false)
                    dacpController?.pause()
                }
                override fun onStop() {
                    if (_videoPlaybackActive.value) stopVideoPlayback()
                }
                override fun onFastForward() {
                    if (_videoPlaybackActive.value) airPlayVideoPlayer.seekBy(VIDEO_SEEK_STEP_MS)
                }
                override fun onRewind() {
                    if (_videoPlaybackActive.value) airPlayVideoPlayer.seekBy(-VIDEO_SEEK_STEP_MS)
                }
                override fun onSeekTo(pos: Long) {
                    if (_videoPlaybackActive.value) airPlayVideoPlayer.scrub(pos / 1000f)
                }
                override fun onSkipToNext() {
                    dacpController?.nextItem()
                }
                override fun onSkipToPrevious() {
                    dacpController?.prevItem()
                }
            })
        }
        mediaReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    ACTION_PLAY_PAUSE -> togglePlayPause()
                    ACTION_NEXT -> dacpController?.nextItem()
                    ACTION_PREV -> dacpController?.prevItem()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_PLAY_PAUSE)
            addAction(ACTION_NEXT)
            addAction(ACTION_PREV)
        }
        ContextCompat.registerReceiver(this, mediaReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        volumeReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.getIntExtra(VolumeBroadcast.EXTRA_STREAM_TYPE, -1) != AudioManager.STREAM_MUSIC) return
                val idx = intent.getIntExtra(VolumeBroadcast.EXTRA_VALUE, -1)
                val prev = intent.getIntExtra(VolumeBroadcast.EXTRA_PREV_VALUE, -1)
                if (idx < 0 || prev < 0 || idx == prev) return
                if (_pendingServerVolEchoes > 0) { _pendingServerVolEchoes--; return }
                if (!_syncClientVol || _connectionCount.value == 0) return
                val target = idx.toFloat() / _serverVolMax()
                Log.d(TAG, "receiver volume $prev -> $idx, sync sender to $target")
                _serverPreZeroIdx = -1
                _driveClientVol(target, if (idx > prev) 1 else -1)
            }
        }
        ContextCompat.registerReceiver(this, volumeReceiver, IntentFilter(VolumeBroadcast.ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED)

        airPlayVideoPlayer.onVideoSize = { width, height, aspect ->
            _videoPlaybackAspect.value = aspect
            _videoPlaybackSize.value = width to height
        }
        airPlayVideoPlayer.onMedia = { metadata, soundOnly ->
            _videoTitle.value = metadata.title?.toString() ?: ""
            if (soundOnly) _showSoundOnly(metadata) else {
                _endSoundOnly.run()
                _updateMediaMetadata()
                if (_openForPicture && !screenShown && shouldLaunchOnConnect()) launchMainActivity(_sessionId)
                // the title can come later, after the user left again
                _openForPicture = false
            }
        }
        airPlayVideoPlayer.onEnded = { _endVideoPlayback("AirPlay Video stopped (player)") }
        airPlayVideoPlayer.onError = { log(it) }
        airPlayVideoPlayer.onPlaybackInfo = { snapshot ->
            if (nativeHandle != 0L) {
                NativeBridge.nativeUpdatePlaybackInfo(nativeHandle, snapshot.position, snapshot.duration, snapshot.senderRate, snapshot.ready, snapshot.ended)
            }
            if (_videoPlaybackActive.value) {
                _updateVideoPlaybackState(snapshot.position, snapshot.rate)
                _videoPlaybackInfo.value = VideoPlaybackInfo(
                    positionMs = (snapshot.position * 1000).toLong(),
                    durationMs = if (snapshot.duration > 0f) (snapshot.duration * 1000).toLong() else 0L,
                    playing = snapshot.playWhenReady,
                    speed = snapshot.speed,
                    skipSilence = snapshot.skipSilence,
                    buffering = snapshot.buffering,
                )
                if (_soundOnly.value) _updateSoundOnly(_videoPlaybackInfo.value)
            }
        }
        lifecycleScope.launch {
            prefs.audioConfigFlow()
                .debounce(AUDIO_CONFIG_DEBOUNCE_MS)
                .collect { audioRenderer.updateConfig(it) }
        }
        lifecycleScope.launch {
            prefs.observe { this[Prefs.VIDEO_AV_OFFSET_MS] }.collect { airPlayVideoPlayer.avOffsetMs = it }
        }
        lifecycleScope.launch {
            prefs.observe { this[Prefs.SYNC_CLIENT_VOLUME] }.collect {
                _syncClientVol = it
                _clientVolDriveEnd()
                _applyClientVol()
            }
        }
        lifecycleScope.launch {
            prefs.changes()
                .filter { Prefs.all[it]?.restart == true }
                .debounce(SERVER_RESTART_DEBOUNCE_MS)
                .collect { _restartServer() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A sticky service is recreated with a null intent after process death.
        // An explicit stopSelf() still cancels restart, as does opting out of
        // background operation before the recreated instance receives its intent.
        val runInBackground = prefs[Prefs.RUN_IN_BACKGROUND]
        if (intent == null && !runInBackground) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val recovering = intent == null || intent.action == ACTION_RESTART_SERVER
        if (intent?.action == ACTION_START_SERVER || recovering) {
            try {
                promoteToForeground()
            } catch (e: IllegalStateException) {
                // expected from Android 12 without "Display over other apps", when Android restarts the service by itself
                log("Android does not allow a start from the background: the receiver waits for the user")
                stopServer()
                return START_NOT_STICKY
            }
            if (recovering && _serverState.value != ServerState.RUNNING) {
                val restarts = prefs.getInt(Prefs.RESTARTS, 0)
                if (restarts >= MAX_RESTARTS) {
                    Log.w(TAG, "The app stopped ${restarts + 1} times, each less than a minute after its start: the receiver waits for the user")
                    stopServer()
                    return START_NOT_STICKY
                }
                // at once: the next crash can come before a later write
                prefs.edit(commit = true) { putInt(Prefs.RESTARTS, restarts + 1) }
                log("Restoring background server after process restart")
            } else if (!recovering) _forgetRestarts.run()
            _startServer(ensureServiceStarted = false)
            if (_serverState.value != ServerState.RUNNING) stopSelf(startId)
        }
        return if (_serverState.value == ServerState.RUNNING && runInBackground) {
            START_STICKY
        } else START_NOT_STICKY
    }

    private val _forgetRestarts = Runnable { prefs.edit { remove(Prefs.RESTARTS) } }

    fun startServer() {
        _forgetRestarts.run()
        _startServer(ensureServiceStarted = true)
    }

    private fun _startServer(ensureServiceStarted: Boolean) {
        if (_serverState.value == ServerState.RUNNING) return
        if (!hasLocalNetwork()) {
            log("Local network permission denied")
            // not an error: MainActivity starts a stopped server when the user allows it
            _failStart(ServerState.STOPPED)
            return
        }
        val effectiveName = prefs[Prefs.SERVER_NAME].ifBlank { deviceName() }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "airplay:server").apply { acquire() }

        nsdManager = NsdServiceManager(this).apply { acquireMulticastLock() }

        val hwAddr = getHwAddr()
        val keyFile = filesDir.resolve("airplay.pem").absolutePath
        val nohold = prefs[Prefs.ALLOW_NEW_CONN]
        val requirePin = prefs[Prefs.REQUIRE_PIN]

        // oboe's OpenSL ES backend (pre-AAudio devices, API < 27) can't discover native
        // rate / burst size itself; feed it AudioManager values so low-latency buffer
        // sizing works there
        // see: https://github.com/google/oboe/blob/main/docs/GettingStarted.md#obtaining-optimal-latency
        NativeBridge.nativeSetDefaultStreamValues(
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 0,
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 0
        )
        nativeHandle = NativeBridge.nativeInit(this, hwAddr, effectiveName, keyFile, nohold, requirePin)
        if (nativeHandle == 0L) {
            log("Native init failed")
            _failStart()
            return
        }
        audioRenderer.attachEngine(nativeHandle)

        // apply settings from preferences
        val maxFps = prefs[Prefs.MAX_FPS]
        val overscanned = prefs[Prefs.OVERSCANNED]
        val audioLatencyMs = prefs[Prefs.AUDIO_LATENCY_MS]
        val (reqW, reqH) = _displaySize(clamp = false)
        val h265 = videoRenderer.selectDecoders(reqW, reqH, maxFps, Prefs.forced(prefs[Prefs.H265]))
        val alac = prefs[Prefs.ALAC_ENABLED]
        val aac = prefs[Prefs.AAC_ENABLED]

        videoRenderer.enforceSdr = prefs[Prefs.ENFORCE_SDR]
        videoRenderer.keyAllowFrameDrop = prefs[Prefs.KEY_ALLOW_FRAME_DROP]
        videoRenderer.selector.maxOperatingRate = Prefs.forced(prefs[Prefs.OPERATING_RATE])
        videoRenderer.benchmarkLog = prefs[Prefs.BENCHMARK_LOG]
        videoRenderer.benchmarkLogCallback = { msg -> logCallback?.invoke(msg) }
        videoRenderer.scheduledOutputBufferRelease = prefs[Prefs.SCHEDULED_OUTPUT_BUFFER_RELEASE]
        NativeBridge.nativeSetH265Enabled(nativeHandle, h265)
        NativeBridge.nativeSetCodecs(nativeHandle, alac, aac)
        val advertiseVideo = prefs[Prefs.ADVERTISE_VIDEO]
        val advertiseMirroring = prefs[Prefs.ADVERTISE_MIRRORING]
        val advertiseAudio = prefs[Prefs.ADVERTISE_AUDIO]
        NativeBridge.nativeSetHlsEnabled(nativeHandle, advertiseVideo)
        NativeBridge.nativeSetLang(nativeHandle, ConfigurationCompat.getLocales(resources.configuration).toLanguageTags().replace(',', ':'))
        NativeBridge.nativeSetFeature(nativeHandle, NativeBridge.FT_MIRROR, advertiseMirroring)
        NativeBridge.nativeSetFeature(nativeHandle, NativeBridge.FT_AUDIO, advertiseAudio)
        NativeBridge.nativeSetPlist(nativeHandle, "overscanned", if (overscanned) 1 else 0)
        NativeBridge.nativeSetPlist(nativeHandle, "pin_each_time", if (prefs[Prefs.PIN_EACH_TIME]) 1 else 0)
        NativeBridge.nativeSetPlist(nativeHandle, "ask", if (!requirePin && prefs[Prefs.ASK_SENDER]) 1 else 0)
        if (audioLatencyMs >= 0) {
            NativeBridge.nativeSetPlist(nativeHandle, "audio_delay_micros", audioLatencyMs * 1000)
        }

        // set display params
        lastOrientation = resources.configuration.orientation
        val (w, h) = _displaySize()
        videoRenderer.setResolution(w, h)
        _videoResolution.value = "${w}x${h}"
        _videoAspect.value = w.toFloat() / h
        _advertiseDisplay(w, h)

        val requestedPort = prefs[Prefs.SERVER_PORT]
        val port = NativeBridge.nativeStart(nativeHandle, requestedPort)
        if (port < 0) {
            log("Failed to start on port $requestedPort")
            _failStart()
            return
        }

        // register mdns services
        val raopTxt = NativeBridge.nativeGetRaopTxtRecords(nativeHandle) ?: emptyMap()
        val airplayTxt = NativeBridge.nativeGetAirplayTxtRecords(nativeHandle) ?: emptyMap()
        val raopName = NativeBridge.nativeGetRaopServiceName(nativeHandle) ?: "AirPlay"
        val resolvedName = NativeBridge.nativeGetServerName(nativeHandle) ?: effectiveName

        val services = buildList {
            if (advertiseAudio) add(MdnsService(raopName, "_raop._tcp", port, raopTxt))
            add(MdnsService(resolvedName, "_airplay._tcp", port, airplayTxt))
        }
        if (prefs[Prefs.USB_ONLY]) {
            usbAdvertiser = UsbMdnsAdvertiser(services) { iface, addr ->
                log(if (iface == null) "USB link down" else "USB link up on $iface (${addr?.hostAddress})")
            }.apply { start() }
        } else if (prefs[Prefs.OWN_MDNS]) {
            usbAdvertiser = UsbMdnsAdvertiser(services, lan = true) { iface, addr ->
                log(if (iface == null) "Network link down" else "Advertising on $iface (${addr?.hostAddress})")
            }.apply { start() }
        } else {
            nsdManager?.register(services)
        }

        _serverState.value = ServerState.RUNNING
        running = true
        RestartJob.schedule(this)
        _mainHandler.removeCallbacks(_forgetRestarts)
        _mainHandler.postDelayed(_forgetRestarts, STABLE_MS)
        if (ensureServiceStarted) {
            ContextCompat.startForegroundService(this, Intent(this, AirPlayService::class.java))
        }
        promoteToForeground()
        log("Server started on port $port")
    }

    private fun _orientationFollowsDevice(): Boolean =
        prefs[Prefs.RESOLUTION] == Prefs.AUTO

    private fun _displaySize(clamp: Boolean = true): Pair<Int, Int> {
        val res = prefs[Prefs.RESOLUTION]
        val portrait = when (res) {
            Prefs.PORTRAIT -> true
            Prefs.LANDSCAPE -> false
            else -> resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        }
        val (rawW, rawH) = realDisplaySize()
        val device = if (portrait != rawH >= rawW) rawH to rawW else rawW to rawH
        if (res == Prefs.PORTRAIT || res == Prefs.LANDSCAPE) return device
        val (w, h) = if (res.contains("x")) {
            res.split("x").let { it[0].toInt() to it[1].toInt() }
        } else device
        if (!clamp) return w to h
        // strict decoders black-screen past their limits; advertised size is only upper bound for senders
        val (maxW, maxH) = videoRenderer.maxResolution()
        return w.coerceAtMost(maxW) to h.coerceAtMost(maxH)
    }

    private fun _advertiseDisplay(w: Int, h: Int) {
        val before = videoRenderer.maxFps
        val fps = videoRenderer.limitFps(w, h, prefs[Prefs.MAX_FPS])
        if (fps < before) log("Decoder does not support ${w}x${h} at $before fps, using $fps")
        NativeBridge.nativeSetPlist(nativeHandle, "maxFPS", fps)
        NativeBridge.nativeSetDisplaySize(nativeHandle, w, h, fps)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation == lastOrientation) return
        lastOrientation = newConfig.orientation
        if (nativeHandle == 0L || _serverState.value != ServerState.RUNNING) return
        if (!_orientationFollowsDevice()) return
        val (w, h) = _displaySize()
        _advertiseDisplay(w, h)
        log("Advertising ${w}x${h} from next session")
    }

    private fun _failStart(state: ServerState = ServerState.ERROR) {
        audioRenderer.detachEngine()
        if (nativeHandle != 0L) {
            NativeBridge.nativeDestroy(nativeHandle)
            nativeHandle = 0L
        }
        nsdManager?.release()
        nsdManager = null
        wakeLock?.release()
        wakeLock = null
        _serverState.value = state
        if (foregroundStarted) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
    }

    fun stopServer() {
        RestartJob.cancel(this)
        _shutdown()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foregroundStarted = false
        stopSelf()
    }

    /**
     * A running receiver also has the keys and the addresses of the senders in memory, and writes the file.
     * So it stops first, which ends all sessions.
     */
    fun forgetPairedSenders() {
        val forget = {
            val file = pairedSendersFile(this)
            if (file.delete() || !file.exists()) log("Paired senders forgotten")
            else {
                Log.w(TAG, "could not delete the paired senders")
                log("Could not forget the paired senders")
            }
        }
        if (_serverState.value == ServerState.RUNNING) _restartServer(forget) else forget()
    }

    private fun _restartServer(whileStopped: () -> Unit = {}) {
        if (_serverState.value != ServerState.RUNNING) return
        _shutdown()
        whileStopped()
        _startServer(ensureServiceStarted = false)
        if (_serverState.value != ServerState.RUNNING) stopSelf()
    }

    private fun _shutdown() {
        audioRenderer.detachEngine()
        if (nativeHandle != 0L) {
            _shuttingDown = true
            NativeBridge.nativeStop(nativeHandle)
            NativeBridge.nativeDestroy(nativeHandle)
            nativeHandle = 0L
            _shuttingDown = false
        }
        dacpController?.reset()
        usbAdvertiser?.stop()
        usbAdvertiser = null
        nsdManager?.release()
        nsdManager = null
        wakeLock?.release()
        wakeLock = null
        _keepWifiAwake(false)
        videoRenderer.release()
        airPlayVideoPlayer.stop()
        mediaSession?.isActive = false
        _audioOnly.value = false
        _videoPlaybackActive.value = false
        _soundOnly.value = false
        _mirroringActive.value = false
        _videoPlaybackInfo.value = VideoPlaybackInfo()
        _lastVideoPollAt = 0
        _videoPollSuppressed = false
        _serverState.value = ServerState.STOPPED
        running = false
        _clearTrack()
        _connectionCount.value = 0
        _sessionOpen.set(false)
        // the next start makes a new PIN
        endPin()
        _question.value?.let { answerSender(it.id, false) }
        _clientVol = null
        _clientVolDriveEnd()
        _applyClientVol()
        _refreshDacpPlayer()
        log("Server stopped")
    }

    fun setVideoSurface(surface: Surface) {
        videoRenderer.setSurface(surface)
    }

    fun clearVideoSurface(surface: Surface) {
        videoRenderer.clearSurface(surface)
    }

    fun setVideoPlaybackSurface(surface: Surface) {
        airPlayVideoPlayer.setSurface(surface)
    }

    fun clearVideoPlaybackSurface(surface: Surface) {
        airPlayVideoPlayer.clearSurface(surface)
    }

    fun setVideoPlaying(playing: Boolean) {
        airPlayVideoPlayer.setPlaying(playing)
    }

    fun seekVideoTo(positionMs: Long) {
        airPlayVideoPlayer.scrub(positionMs / 1000f)
    }

    fun setVideoScrubbing(enabled: Boolean) {
        airPlayVideoPlayer.setScrubbing(enabled)
    }

    fun setVideoSpeed(speed: Float) {
        airPlayVideoPlayer.setSpeed(speed)
    }

    fun setVideoSkipSilence(enabled: Boolean) {
        airPlayVideoPlayer.setSkipSilence(enabled)
    }

    fun seekVideoBy(deltaMs: Long) {
        airPlayVideoPlayer.seekBy(deltaMs)
    }

    fun stopVideoPlayback() = _endVideoPlayback("AirPlay Video stopped (local)")

    fun downloadVideo() {
        _videoLocation.value?.let { videoDownloader?.start(it) }
    }

    private fun _endVideoPlayback(message: String) {
        if (!_videoPlaybackActive.value) return
        // lingering polls after a stop must not bounce the UI back to a pending session
        _videoPollSuppressed = true
        _videoPlaybackActive.value = false
        // a video that is over before it is ready: its sender still waits for the answer to /play
        if (nativeHandle != 0L) NativeBridge.nativeEndPlayWait(nativeHandle)
        airPlayVideoPlayer.stop()
        // the next song comes as a new stream: keep the music screen until then
        _mainHandler.postDelayed(_endSoundOnly, VIDEO_POLL_PENDING_TIMEOUT_MS)
        if (!_audioOnly.value) mediaSession?.isActive = false
        _updateMediaMetadata()
        log(message)
    }

    override fun onDestroy() {
        _releaseAudioFocus()
        stopServer()
        dacpPlayer.release()
        mediaReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        mediaReceiver = null
        volumeReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        volumeReceiver = null
        dacpController?.release()
        dacpController = null
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }

    // RaopCallbackHandler (called from native threads)

    override fun onVideoData(data: ByteArray, ntpTimeNs: Long, isH265: Boolean) {
        videoRenderer.feedFrame(data, ntpTimeNs, isH265)
    }

    override fun onVideoSessionPoll() {
        _openSession()
        _lastVideoPollAt = SystemClock.elapsedRealtime()
    }

    override fun onVideoPlay(location: String, startPositionSeconds: Float) {
        val opened = _openSession()
        // before the player gets the new video: until then its events are of the last one
        _mainHandler.post { _openForPicture = !opened }
        clearPin()
        _videoLocation.value = location
        _videoPlaySeq.value++
        _videoPollSuppressed = false
        _videoPlaybackInfo.value = VideoPlaybackInfo(positionMs = (startPositionSeconds * 1000).toLong())
        _videoPlaybackAspect.value = 16f / 9f
        _videoPlaybackSize.value = null
        _videoTitle.value = ""
        // the song before the video must not come back after it; music that resumes announces itself again
        _setAudioOnly(false)
        Telemetry.used()
        _videoPlaybackActive.value = true
        // a song can also come outside the audio mode; the music screen keeps its song until the next one
        if (!_soundOnly.value) _clearTrack()
        _mainHandler.removeCallbacks(_endSoundOnly)
        airPlayVideoPlayer.play(location, startPositionSeconds)
        // claim media-button routing for keys that arrive as media-session events
        mediaSession?.isActive = true
        val scheme = location.substringBefore("://", missingDelimiterValue = "").lowercase()
            .let { if (it.isEmpty() || it in LOGGED_SCHEMES) it else "other" }
        log("AirPlay Video play: $scheme://$REDACTED @ ${startPositionSeconds}s")
    }

    private fun _showSoundOnly(metadata: androidx.media3.common.MediaMetadata) {
        if (!_soundOnly.value) log("AirPlay Video without a picture: shown as music")
        _soundOnly.value = true
        val art = metadata.artworkData
        val cover = if (art.contentEquals(_coverArtBytes)) _trackInfo.value.coverArt else art?.let(TrackInfo::decodeCover)
        _coverArtBytes = art
        _trackInfo.value = TrackInfo(
            title = metadata.title?.toString() ?: getString(R.string.unknown_track),
            artist = metadata.artist?.toString() ?: "",
            album = metadata.albumTitle?.toString() ?: "",
            coverArt = cover,
        )
        _updateMediaMetadata()
        _refreshDacpPlayer()
    }

    private fun _updateSoundOnly(info: VideoPlaybackInfo) {
        _positionMs.value = info.positionMs
        _progressBaseTime = 0
        if (_durationMs.value == info.durationMs && _playing.value == info.playing) return
        _durationMs.value = info.durationMs
        _playing.value = info.playing
        _refreshDacpPlayer()
        _updateMediaMetadata()
    }

    private val _endSoundOnly = Runnable {
        if (!_soundOnly.value) return@Runnable
        _soundOnly.value = false
        // with a film on, the track is still the song before it
        if (!_audioOnly.value || _videoPlaybackActive.value) _clearTrack()
        _refreshDacpPlayer()
        _updateMediaNotification()
    }

    /** This device plays a stream without a picture itself, so play and pause need no command to the sender. */
    private fun _playLocally(playing: Boolean): Boolean {
        if (!_soundOnly.value || !_videoPlaybackActive.value) return false
        _playing.value = playing
        airPlayVideoPlayer.setPlaying(playing)
        _refreshDacpPlayer()
        _updateMediaNotification()
        return true
    }

    /** Rewind or fast forward: the sender scans until [scanEnd], a stream without a picture moves one step. */
    fun scanBegin(forward: Boolean) {
        if (_soundOnly.value) seekVideoBy(if (forward) VIDEO_SEEK_STEP_MS else -VIDEO_SEEK_STEP_MS)
        else dacpController?.run { if (forward) beginFastForward() else beginRewind() }
    }

    fun scanEnd() {
        if (!_soundOnly.value) dacpController?.playResume()
    }

    override fun onVideoScrub(positionSeconds: Float) {
        airPlayVideoPlayer.scrub(positionSeconds)
    }

    override fun onVideoRate(rate: Float) {
        airPlayVideoPlayer.setRate(rate)
    }

    override fun onVideoStop() = _endVideoPlayback("AirPlay Video stopped")

    override fun onAudioFormat(ct: Int, spf: Int, usingScreen: Boolean) {
        _openSession()
        clearPin()
        audioRenderer.start()
        audioRenderer.setFormat(ct, spf)
        if (!usingScreen) _setPlaying(true)
        if (!usingScreen && !_audioOnly.value) {
            // pure music streaming (not screen mirroring audio)
            Telemetry.used()
            _setAudioOnly(true)
        }
        log("Audio format: ct=$ct spf=$spf screen=$usingScreen")
    }

    override fun onVideoSize(srcW: Float, srcH: Float, w: Float, h: Float) {
        clearPin()
        if (w > 0 && h > 0) {
            _videoAspect.value = w / h
            _videoResolution.value = "${w.toInt()}x${h.toInt()}"
            videoRenderer.setResolution(w.toInt(), h.toInt())
            if (!_mirroringActive.value) Telemetry.used()
            _mirroringActive.value = true
        }
        log("Video size: ${srcW}x${srcH} -> ${w}x${h}")
    }

    override fun onClientVolume(db: Float) {
        val frac = _dbToFrac(db)
        _clientVol = frac
        Log.d(TAG, "sender volume ${db}dB, frac $frac")
        _mainHandler.post {
            val driving = _clientVolTarget >= 0f
            if (driving) _clientVolStep()
            if (!driving || !_syncClientVol) _applyClientVol()
        }
    }

    override fun onClientVolumeQuery(): Float {
        val db = _fracToDb(_clientVolExpected())
        Log.d(TAG, "sender volume query -> ${db}dB")
        return db
    }

    private fun _clientVolExpected(): Float = if (_syncClientVol) _serverVolFrac() else _clientVol ?: 1f

    fun clientVolume(): Float = _clientVol ?: _clientVolExpected()

    fun setClientVolume(frac: Float) {
        _driveClientVol(frac, if (frac > clientVolume()) 1 else -1)
    }

    private fun _applyClientVol() {
        val frac = _clientVol
        if (!_syncClientVol) {
            _setClientGain(_clientGain(frac ?: 1f))
            return
        }
        _setClientGain(1f)
        if (frac == null) return
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val idx = _serverVolIdx(frac)
        _serverPreZeroIdx = if (idx == 0) (if (_serverPreZeroIdx < 0) cur else _serverPreZeroIdx) else -1
        if (idx != cur) {
            _pendingServerVolEchoes++
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, idx, 0)
        }
    }

    private fun _setClientGain(gain: Float) {
        if (gain == audioRenderer.clientGain) return
        audioRenderer.setClientGain(gain)
        airPlayVideoPlayer.setClientGain(gain)
    }

    private fun _serverVolMax() = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    private fun _serverVolIdx(frac: Float) = (frac * _serverVolMax()).roundToInt()
    private fun _serverVolFrac() = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / _serverVolMax()

    private fun _driveClientVol(target: Float, hint: Int) {
        val active = _clientVolTarget >= 0f
        _clientVolTarget = target
        _clientVolHint = hint
        _clientVolDir = 0
        _clientVolSteps = 0
        if (!active) _clientVolStep()
    }

    private fun _clientVolStep() {
        _mainHandler.removeCallbacks(_clientVolTimeout)
        val target = _clientVolTarget
        if (target < 0f) return
        val frac = _clientVol
        val want = when {
            frac == null -> _clientVolHint
            abs(target - frac) <= CLIENT_VOL_EPS -> 0
            target > frac -> 1
            else -> -1
        }
        if (want == 0 || (_clientVolDir != 0 && want != _clientVolDir) || _clientVolSteps >= CLIENT_VOL_MAX_STEPS) {
            _clientVolDriveEnd()
            return
        }
        _clientVolDir = want
        _clientVolSteps++
        if (want > 0) dacpController?.volumeUp() else dacpController?.volumeDown()
        _mainHandler.postDelayed(_clientVolTimeout, CLIENT_VOL_TIMEOUT_MS)
    }

    private fun _clientVolDriveEnd() {
        _mainHandler.removeCallbacks(_clientVolTimeout)
        if (_clientVolTarget >= 0f) Log.d(TAG, "sender volume drive done: sender $_clientVol, target $_clientVolTarget")
        _clientVolTarget = -1f
        _clientVolDir = 0
    }

    private var _audioFocus: Any? = null

    /** Asks other players (Spotify, YouTube Music...) to pause, from the start of a session to its end. */
    private fun _takeAudioFocus() {
        if (!prefs[Prefs.PAUSE_OTHER_AUDIO] || _audioFocus != null) return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val req = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setOnAudioFocusChangeListener({ }, _mainHandler)
                .build()
            if (audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) _audioFocus = req
        } else {
            val l = AudioManager.OnAudioFocusChangeListener { }
            @Suppress("DEPRECATION")
            if (audioManager.requestAudioFocus(l, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) _audioFocus = l
        }
    }

    private fun _releaseAudioFocus() {
        val f = _audioFocus ?: return
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && f is android.media.AudioFocusRequest) {
            audioManager.abandonAudioFocusRequest(f)
        } else if (f is AudioManager.OnAudioFocusChangeListener) {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(f)
        }
        _audioFocus = null
    }

    /** The Wi-Fi radio sleeps for short times to save power, and packets then arrive late. */
    private fun _keepWifiAwake(on: Boolean) {
        try {
            _wifiLocks.forEach { if (on) it.acquire() else it.release() }
        } catch (e: RuntimeException) {
            // for example too many locks on the device: the session works without it
            Log.w(TAG, "Android refused the Wi-Fi lock", e)
        }
    }

    override fun onConnectionInit() {
        _connectionCount.value++
        if (_connectionCount.value == 1) _keepWifiAwake(true)
        log("Sender connected (${_connectionCount.value})")
    }

    /**
     * The first sound, picture, video or PIN of a sender. A connection alone is not enough: other devices
     * connect for some milliseconds only to see if the receiver answers, and that must not open the app.
     * Returns false if the session was open before.
     */
    private fun _openSession(plays: Boolean = true): Boolean {
        if (_connectionCount.value == 0 || !_sessionOpen.compareAndSet(false, true)) return false
        // the sender comes back with the typed PIN: still the session that opened the app
        val session = if (_sessionLeft.getAndSet(false)) _sessionId else ++_sessionId
        if (plays) _mainHandler.post { _takeAudioFocus() }
        if (shouldLaunchOnConnect()) launchMainActivity(session)
        return true
    }

    override fun onConnectionDestroy() {
        _connectionCount.value = (_connectionCount.value - 1).coerceAtLeast(0)
        if (_connectionCount.value == 0) {
            _keepWifiAwake(false)
            // clients may drop without POST /stop; must run before the poll-state reset
            _endVideoPlayback("AirPlay Video stopped (disconnect)")
            _mainHandler.post(_endSoundOnly)
            // last client gone: release audio output devices to save power
            audioRenderer.stop()
            _audioOnly.value = false
            _lastVideoPollAt = 0
            _videoPollSuppressed = false
            _clearTrack()
            dacpController?.reset()
            _clientVol = null
            _mainHandler.post {
                _clientVolDriveEnd()
                if (_serverPreZeroIdx >= 0) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, _serverPreZeroIdx, 0)
                    _serverPreZeroIdx = -1
                }
                _applyClientVol()
            }
            mediaSession?.isActive = false
            _refreshDacpPlayer()
            _updateMediaNotification()
            if (_sessionOpen.getAndSet(false) && !_shuttingDown) {
                _sessionLeft.set(true)
                // an iPhone or iPad closes its connection while the user types the PIN: [endPin] ends that session.
                // A sender can also leave before the user answers: [answerSender]
                if (_lastPin == null && _question.value == null) _sessionOver()
            }
            _mainHandler.post { _releaseAudioFocus() }
        }
        log("Sender disconnected (${_connectionCount.value})")
    }

    override fun onConnectionReset(reason: Int) {
        log("Connection reset: $reason")
    }

    override fun onDisplayPin(pin: String) {
        _openSession()
        // also for the same PIN: the user may have closed the dialog
        _lastPin = pin
        pinCallback?.invoke(pin)
        _updateMediaNotification()
        _mainHandler.removeCallbacks(_endPin)
        _mainHandler.postDelayed(_endPin, PIN_SHOWN_MS)
    }

    private val _endPin = Runnable { endPin() }

    /** The user closed the PIN, or nobody typed it in time. */
    fun endPin() {
        clearPin()
        _sessionOver()
    }

    override fun onAskSender(id: Int, name: ByteArray, address: String) {
        _question.value = SenderQuestion(id, senderName(name), address)
        // other players pause only after "Allow". During a session, the app can be behind another one or in a small window
        if (!_openSession(plays = false) && shouldLaunchOnConnect()) launchMainActivity(_sessionId)
        _updateMediaNotification()
        _mainHandler.removeCallbacks(_noAnswer)
        _mainHandler.postDelayed(_noAnswer, ANSWER_MS)
    }

    private val _noAnswer = Runnable { _question.value?.let { answerSender(it.id, false) } }

    fun answerSender(id: Int, allow: Boolean) {
        if (_question.value?.id != id) return
        _mainHandler.removeCallbacks(_noAnswer)
        _question.value = null
        if (nativeHandle != 0L) NativeBridge.nativeAnswerSender(nativeHandle, id, allow)
        if (allow && _sessionOpen.get()) _takeAudioFocus()
        _updateMediaNotification()
        _sessionOver()
    }

    private fun _sessionOver() {
        val session = _sessionId
        if (_sessionLeft.getAndSet(false)) _endedSession.value = session
    }

    override fun onMetadata(data: ByteArray) {
        val map = DmapParser.parse(data)
        val previous = _trackInfo.getAndUpdate { TrackInfo.fromDmap(map, it.coverArt) }
        val info = _trackInfo.value
        // a sender sends no message for "no cover", and the cover can come just before or after the track;
        // only a new cover stops the wait, because a sender repeats its track messages
        if (info.coverArt != null && !previous.sharesCoverWith(info) &&
            SystemClock.elapsedRealtime() - _coverArtAt > COVER_BEFORE_TRACK_MS) {
            _mainHandler.postDelayed(_dropOldCover, COVER_WAIT_MS)
        }
        if (info.durationMs > 0) _durationMs.value = info.durationMs
        _updateMediaMetadata()
        _refreshDacpPlayer()
        log("Track: ${info.artist} - ${info.title} (${info.album})")
    }

    private val _dropOldCover = Runnable {
        _coverArtBytes = null
        _trackInfo.update { it.copy(coverArt = null) }
        _updateMediaMetadata()
        _refreshDacpPlayer()
    }

    override fun onCoverArt(data: ByteArray) {
        val known = data.contentEquals(_coverArtBytes)
        val bmp = if (known) null else TrackInfo.decodeCover(data) ?: return
        _coverArtAt = SystemClock.elapsedRealtime()
        _mainHandler.removeCallbacks(_dropOldCover)
        if (bmp == null) return
        log("Cover: ${bmp.width}x${bmp.height}, ${data.size / 1024} KB")
        _coverArtBytes = data
        _trackInfo.update { it.copy(coverArt = bmp) }
        _updateMediaMetadata()
        _refreshDacpPlayer()
    }

    override fun onProgress(start: Long, curr: Long, end: Long) {
        val rate = 44100.0
        val posMs = ((curr - start) / rate * 1000).toLong().coerceAtLeast(0)
        val durMs = ((end - start) / rate * 1000).toLong().coerceAtLeast(0)
        // pause/resume transitions emit degenerate progress; keep the last good value
        if (durMs <= 0) return
        _positionMs.value = posMs
        _durationMs.value = durMs
        _progressBaseMs = posMs
        _progressBaseTime = SystemClock.elapsedRealtime()
        // the sender confirms a pause with one more report; a resume on the sender reports again later
        if (SystemClock.elapsedRealtime() - _pausedAt > PAUSE_REPORT_MS) _playing.value = true
        _updatePlaybackState()
        _refreshDacpPlayer()
    }

    override fun onAudioTeardown() {
        _setPlaying(false)
    }

    // from upstream PR #96 (by lykart): a skip and a seek flush too, so only a flush without new sound is a pause
    override fun onAudioFlush() {
        _mainHandler.removeCallbacks(_flushPause)
        _mainHandler.postDelayed(_flushPause, FLUSH_PAUSE_MS)
    }

    private val _flushPause = Runnable {
        // a film and mirroring have their own state, and a pause from the TV must not end with late sound
        if (!_audioOnly.value || _videoPlaybackActive.value || !_playing.value) return@Runnable
        _setPlaying(false)
        _pausedByFlush = true
    }

    override fun onAudioResume() {
        _mainHandler.post {
            _mainHandler.removeCallbacks(_flushPause)
            if (_pausedByFlush) _setPlaying(true)
        }
    }

    override fun onDacpId(dacpId: String, activeRemote: String) {
        dacpController?.update(dacpId, activeRemote)
        log("DACP: $dacpId")
    }

    /**
     * Forwards TV-remote keys to the sender over DACP while the screen is being mirrored,
     * so play/pause/volume on the projector remote control the app playing on the iPhone.
     * Returns true when the key was consumed.
     */
    fun handleMirrorRemoteKey(event: KeyEvent): Boolean {
        if (!prefs[Prefs.REMOTE_KEYS_TO_SENDER]) return false
        if (_audioOnly.value || _videoPlaybackActive.value) return false
        val dacp = dacpController ?: return false
        if (dacp.dacpId.isEmpty()) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        val up = event.action == KeyEvent.ACTION_UP
        val first = down && event.repeatCount == 0
        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_HEADSETHOOK -> { if (first) { dacp.playPause(); log("Remote: play/pause") } }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (first) dacp.play() }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (first) dacp.pause() }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { if (first) dacp.nextItem() }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { if (first) dacp.prevItem() }
            else -> return false
        }
        return true
    }

    override fun onMirrorRunning(running: Boolean) {
        if (running) _openSession()
        // a mirror that starts directly after a song must not wait for the music screen to end
        if (running) _mainHandler.post(_endSoundOnly)
        if (running) videoRenderer.startSession() else {
            videoRenderer.stopSession()
            _mirroringActive.value = false
        }
        _setAudioOnly(!running)
    }

    private fun _setAudioOnly(audioOnly: Boolean) {
        val prev = _audioOnly.value
        _audioOnly.value = audioOnly
        _refreshDacpPlayer()
        if (audioOnly && !prev) {
            mediaSession?.isActive = true
            log("Audio mode")
        } else if (!audioOnly && prev) {
            mediaSession?.isActive = false
            _clearTrack()
            log("Audio mode ended")
        }
    }

    private fun _clearTrack() {
        _coverArtBytes = null
        _trackInfo.value = TrackInfo()
        _positionMs.value = 0
        _durationMs.value = 0
        _updateMediaMetadata()
    }

    private fun _updateMediaMetadata() {
        // the sender can announce a song during a film: it must not replace the title of the film
        val film = _videoPlaybackActive.value && !_soundOnly.value
        val info = if (film) TrackInfo(title = _videoTitle.value) else _trackInfo.value
        val durationMs = if (film) _videoPlaybackInfo.value.durationMs else _durationMs.value
        val builder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, info.title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, info.artist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, info.album)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
        info.coverArt?.let { builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it) }
        mediaSession?.setMetadata(builder.build())
        _updateMediaNotification()
    }

    fun togglePlayPause() {
        val nowPlaying = !_playing.value
        if (_playLocally(nowPlaying)) return
        _setPlaying(nowPlaying)
        dacpController?.let { if (nowPlaying) it.play() else it.pause() }
    }

    private fun _setPlaying(playing: Boolean) {
        _mainHandler.removeCallbacks(_flushPause)
        _pausedByFlush = false
        if (!playing) {
            // freeze position, before the flag stops the extrapolation
            _positionMs.value = currentPositionMs()
            _progressBaseTime = 0
            _pausedAt = SystemClock.elapsedRealtime()
        }
        _playing.value = playing
        _refreshDacpPlayer()
        if (playing) {
            // resume extrapolation from current position
            _progressBaseMs = _positionMs.value
            _progressBaseTime = SystemClock.elapsedRealtime()
        }
        _updatePlaybackState()
    }

    private fun _updatePlaybackState() {
        // the sender's silent raop audio session must not overwrite video session state
        if (_videoPlaybackActive.value) return
        val isPlaying = _playing.value
        val pbState = if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val speed = if (isPlaying) 1f else 0f
        val state = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
            )
            .setState(pbState, _positionMs.value, speed, SystemClock.elapsedRealtime())
            .build()
        mediaSession?.setPlaybackState(state)
        _updateMediaNotification()
    }

    // consumers extrapolate position from (position, speed, updateTime): push only discontinuities
    private fun _updateVideoPlaybackState(positionSeconds: Float, rate: Float) {
        val playing = rate > 0f
        val posMs = (positionSeconds * 1000).toLong()
        val now = SystemClock.elapsedRealtime()
        val expectedMs = _lastVideoStatePosMs +
            if (_lastVideoStateRate > 0f) ((now - _lastVideoStateAtMs) * _lastVideoStateRate).toLong() else 0L
        if (rate == _lastVideoStateRate && abs(posMs - expectedMs) < 1000) return
        _lastVideoStateRate = rate
        _lastVideoStatePosMs = posMs
        _lastVideoStateAtMs = now
        val state = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_STOP or
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackStateCompat.ACTION_FAST_FORWARD or
                    PlaybackStateCompat.ACTION_REWIND or
                    PlaybackStateCompat.ACTION_SEEK_TO
            )
            .setState(
                if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                posMs,
                rate,
                now
            )
            .build()
        mediaSession?.setPlaybackState(state)
    }

    private var _lastVideoStateRate = -1f
    private var _lastVideoStatePosMs = 0L
    private var _lastVideoStateAtMs = 0L

    private fun _refreshDacpPlayer() {
        _mainHandler.post { dacpPlayer.refresh() }
    }

    private fun clearPin() {
        if (_lastPin == null) return
        _mainHandler.removeCallbacks(_endPin)
        _lastPin = null
        pinCallback?.invoke(null)
        _updateMediaNotification()
    }

    fun collectDebugInfo() = DebugInfo(
        videoCodec = videoRenderer.codecName,
        videoRes = _videoResolution.value,
        videoFps = videoRenderer.fps,
        videoBitrate = videoRenderer.bitrateBps,
        videoFrames = videoRenderer.frameCount,
        droppedFrames = videoRenderer.droppedFrames,
        framePacingJitterUs = videoRenderer.framePacingJitterUs,
        audioCodec = audioRenderer.codecLabel,
        serverVolume = 100 * audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / _serverVolMax(),
        clientVolume = (100 * clientVolume()).roundToInt(),
        audio = audioRenderer.audioDebug(),
        connections = _connectionCount.value,
    )

    // helpers

    private fun getHwAddr(): ByteArray {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            for (iface in interfaces) {
                if (iface.name.startsWith("wlan") || iface.name.startsWith("eth")) {
                    val mac = iface.hardwareAddress
                    if (isUsableMac(mac)) return mac!!
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to get hardware address", e)
        }

        // fall back to stable per-install random address
        return persistedRandomMac()
            ?: byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte())
    }

    private fun isUsableMac(mac: ByteArray?): Boolean =
        mac != null && mac.size == 6 &&
            mac.any { it != 0.toByte() } &&
            !(mac[0] == 0x02.toByte() && mac.drop(1).all { it == 0.toByte() })

    private fun persistedRandomMac(): ByteArray? {
        macFromString(prefs.getString(Prefs.FALLBACK_MAC_ADDRESS, null))
            ?.takeIf { isUsableMac(it) }?.let { return it }
        repeat(10) {
            val mac = randomAaiMac()
            if (isUsableMac(mac)) {
                prefs.edit().putString(Prefs.FALLBACK_MAC_ADDRESS, macToString(mac)).apply()
                return mac
            }
        }
        return null
    }

    // random locally-administered unicast MAC in AAI SLAP quadrant
    private fun randomAaiMac(): ByteArray {
        val mac = ByteArray(6).also { SecureRandom().nextBytes(it) }
        mac[0] = ((mac[0].toInt() and 0xF0) or 0x0A).toByte()
        return mac
    }

    private fun macToString(mac: ByteArray): String = mac.joinToString(":") { "%02x".format(it) }

    private fun macFromString(s: String?): ByteArray? {
        if (s == null) return null
        return try {
            s.split(":").map { it.toInt(16).toByte() }.toByteArray()
        } catch (e: Exception) { null }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel),
            NotificationManager.IMPORTANCE_LOW
        )
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        return _buildMediaNotification()
    }

    private fun promoteToForeground() {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        )
        foregroundStarted = true
    }

    private fun shouldLaunchOnConnect(): Boolean {
        return prefs[Prefs.LAUNCH_ON_CONNECT]
    }

    private fun _buildMediaNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val info = _trackInfo.value
        val isAudio = (_audioOnly.value || _soundOnly.value) && info.title.isNotEmpty()

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(pi)
            .setOngoing(true)

        if (isAudio) {
            builder.setContentTitle(info.title).setContentText(info.artist).setSubText(info.album)
            info.coverArt?.let { builder.setLargeIcon(it) }
            mediaSession?.sessionToken?.let { token ->
                builder.setStyle(
                    MediaNotificationCompat.MediaStyle()
                        .setMediaSession(token)
                        .setShowActionsInCompactView(0, 1, 2)
                )
                // transport action buttons
                builder.addAction(android.R.drawable.ic_media_previous, "Prev", _mediaAction(ACTION_PREV))
                builder.addAction(android.R.drawable.ic_media_pause, "Pause", _mediaAction(ACTION_PLAY_PAUSE))
                builder.addAction(android.R.drawable.ic_media_next, "Next", _mediaAction(ACTION_NEXT))
            }
        } else {
            val question = _question.value
            if (_lastPin != null) {
                builder.setContentTitle(getString(R.string.notification_pin_title))
                    .setContentText(getString(R.string.notification_pin_text, _lastPin))
            } else if (question != null) {
                builder.setContentTitle(getString(R.string.ask_title)).setContentText(question.name.ifEmpty { question.address })
            } else {
                builder.setContentTitle(getString(R.string.notification_title))
                    .setContentText(getString(R.string.notification_text))
            }
        }
        return builder.build()
    }

    private fun launchMainActivity(sessionId: Long) {
        Handler(Looper.getMainLooper()).post {
            val launchIntent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra(EXTRA_AUTO_LAUNCH, true)
                .putExtra(EXTRA_LAUNCHED_FOR_SESSION, sessionId)
            try {
                startActivity(launchIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to launch activity", e)
            }
        }
    }

    private fun _mediaAction(action: String): PendingIntent {
        val intent = Intent(action).setPackage(packageName)
        return PendingIntent.getBroadcast(
            this,
            action.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun _updateMediaNotification() {
        if (_serverState.value != ServerState.RUNNING) return
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, _buildMediaNotification())
    }

    enum class ServerState {
        STOPPED,
        RUNNING,
        ERROR
    }

    companion object {
        const val EXTRA_AUTO_LAUNCH = "io.github.jqssun.airplay.AUTO_LAUNCH"
        private const val TAG = "AirPlayService"
        // stands in for everything after "<scheme>://" in a logged video URL, which names
        // what the user is watching (this log is also saved and shared by "Export logs");
        // same text as REDACTED in android_raop_callbacks.c
        private const val REDACTED = "[REDACTED]"
        // only these schemes are named in the log, any other text before "://" may be private;
        // same list as android_raop_callbacks.c
        private val LOGGED_SCHEMES = setOf("http", "https", "mlhls")
        private const val CLIENT_VOL_EPS = 0.033f
        private const val CLIENT_VOL_MAX_STEPS = 32
        private const val CLIENT_VOL_TIMEOUT_MS = 800L
        private const val CHANNEL_ID = "airplay_service"
        private const val NOTIFICATION_ID = 1
        const val ACTION_PLAY_PAUSE = "io.github.jqssun.airplay.PLAY_PAUSE"
        const val ACTION_NEXT = "io.github.jqssun.airplay.NEXT"
        const val ACTION_PREV = "io.github.jqssun.airplay.PREV"
        const val ACTION_START_SERVER = "io.github.jqssun.airplay.START_SERVER"
        const val ACTION_RESTART_SERVER = "io.github.jqssun.airplay.RESTART_SERVER"
        /** The server runs in this process. */
        @Volatile var running = false
        // a crash after a longer time does not count for the loop of crashes
        private const val STABLE_MS = 60_000L
        private const val MAX_RESTARTS = 2
        const val EXTRA_LAUNCHED_FOR_SESSION = "io.github.jqssun.airplay.LAUNCHED_FOR_SESSION"
        // shared with dpad/double-tap seeks
        const val VIDEO_SEEK_STEP_MS = 10_000L
        const val VIDEO_POLL_PENDING_TIMEOUT_MS = 3_000L

        // the PIN leaves the screen this long after the last request for it
        private const val PIN_SHOWN_MS = 120_000L
        // no answer to the question about a new sender means "Refuse"
        private const val ANSWER_MS = 30_000L
        /** One key per line; nativeInit makes this name from its key file. */
        fun pairedSendersFile(context: Context) = context.filesDir.resolve("airplay.pem.clients")
        // measured on iPadOS: the report of a pause comes after 0.3 s, of a quick resume after 4 s
        private const val PAUSE_REPORT_MS = 2_000L
        // a skip or a seek sends new sound within this time
        private const val FLUSH_PAUSE_MS = 350L
        // a real cover comes well within this time of its track
        private const val COVER_WAIT_MS = 3_000L
        // measured on iPadOS: 0.14 s; longer keeps the cover of a track that was skipped at once
        private const val COVER_BEFORE_TRACK_MS = 500L
        private const val AUDIO_CONFIG_DEBOUNCE_MS = 500L
        private const val SERVER_RESTART_DEBOUNCE_MS = 500L

        // airplay volume is linear in dB along sender slider
        private fun _dbToFrac(db: Float) = if (db <= -144f) 0f else ((db + 30f) / 30f).coerceIn(0f, 1f)
        private fun _fracToDb(frac: Float) = if (frac <= 0f) -144f else -30f + 30f * frac
        private fun _clientGain(frac: Float) = if (frac <= 0f) 0f else 10f.pow(_fracToDb(frac) / 20f)
    }
}
