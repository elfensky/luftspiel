package io.github.jqssun.airplay

import android.Manifest
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.ui.MainScreen
import io.github.jqssun.airplay.ui.hasPip
import io.github.jqssun.airplay.ui.isTvDevice
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import io.github.jqssun.airplay.viewmodel.LocalNetworkAccess
import io.github.jqssun.airplay.viewmodel.MainViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var service: AirPlayService? = null
    private val _dismissAfterSession = MutableStateFlow(0L)
    private var _resumedSinceStop = false
    private var _handledEnd = 0L
    val isInPip = mutableStateOf(false)
    private val logCallback: (String) -> Unit = { viewModel.addLog(it) }
    private val pinCallback: (String?) -> Unit = { viewModel.showPin(it) }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = (binder as? AirPlayService.LocalBinder)?.service ?: return
            service = svc
            svc.logCallback = logCallback
            svc.pinCallback = pinCallback
            viewModel.bindService(svc)
            // the session that opened this screen; also sees an end that came before this bind
            lifecycleScope.launch {
                combine(svc.endedSession, _dismissAfterSession) { ended, session ->
                    if (session != 0L && ended == session) ended else 0L
                }.collect { ended ->
                    if (ended != 0L) {
                        _dismissAfterSession.value = 0L
                        _afterSession(svc, ended, openedForIt = true)
                    }
                }
            }
            // any later session: ids only grow, and the value present at bind time ended earlier
            val boundEnd = svc.endedSession.value
            lifecycleScope.launch {
                svc.endedSession.filter { it > boundEnd }.collect { ended ->
                    if (ended != 0L) _afterSession(svc, ended, openedForIt = false)
                }
            }
            svc.screenShown = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (svc.screenShown) _refreshForeground()
            _autoStart()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            viewModel.unbindService()
        }
    }

    private val permissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { if (it.isNotEmpty()) _syncLocalNetwork(requested = true) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) _noteLaunchIntent(intent)
        else _dismissAfterSession.value = savedInstanceState.getLong(KEY_DISMISS_AFTER_SESSION)
        enableEdgeToEdge()
        _turnScreenOn(intent.getBooleanExtra(AirPlayService.EXTRA_AUTO_LAUNCH, false))

        val missing = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !_granted(Manifest.permission.POST_NOTIFICATIONS)) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (!hasLocalNetwork()) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
        if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())

        bindService(Intent(this, AirPlayService::class.java), connection, BIND_AUTO_CREATE)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    viewModel.updateFromService()
                    delay(200)
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.pref(Prefs.KEEP_SCREEN_ON), viewModel.connectionCount, viewModel.pinCode, viewModel.question) { keep, _, _, _ ->
                    keep && _inUse
                }.collect { on ->
                    if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        // auto-enter pre-declared in pip params
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && _pipSupported) {
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    combine<Any, Unit>(
                        viewModel.serverState, viewModel.connectionCount, viewModel.mirroringActive,
                        viewModel.videoPlaybackActive, viewModel.videoPlaybackAspect,
                        viewModel.videoAspect
                    ) { }.collect { setPictureInPictureParams(_pipParams()) }
                }
            }
        }

        // music after a film or a mirror would leave a black small window
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.audioOnly, viewModel.mirroringActive, viewModel.videoPlaybackActive) { audio, mirror, film ->
                    audio && !mirror && !film
                }.collectLatest { music ->
                    // a sender that changes from mirroring to a film is without a picture for a moment
                    delay(3_000)
                    if (music && isInPip.value) moveTaskToBack(true)
                }
            }
        }

        setContent {
            val theme by viewModel.pref(Prefs.THEME).collectAsState()
            val accent by viewModel.pref(Prefs.ACCENT).collectAsState()
            val dark = when (theme) {
                Prefs.LIGHT -> false
                Prefs.DARK, Prefs.BLACK -> true
                else -> isSystemInDarkTheme()
            }
            // enableEdgeToEdge only tracks the system setting, so keep bar icons in step with the override
            LaunchedEffect(dark) {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            AirPlayTheme(darkTheme = dark, black = theme == Prefs.BLACK, accent = accent) {
                MainScreen(
                    viewModel = viewModel,
                    isInPip = isInPip.value,
                    onSurfaceAvailable = { viewModel.onSurfaceAvailable(it) },
                    onSurfaceDestroyed = { viewModel.onSurfaceDestroyed(it) },
                    onPip = { enterPip() },
                    onLocalNetwork = ::_requestLocalNetwork
                )
            }
        }
    }

    private fun _granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun _autoStart() {
        val svc = service ?: return
        if (viewModel.pref(Prefs.AUTO_START).value && svc.serverState.value == AirPlayService.ServerState.STOPPED && hasLocalNetwork()) {
            viewModel.startServer()
        }
    }
    
    private fun _refreshForeground() {
        if (service?.serverState?.value == AirPlayService.ServerState.RUNNING) {
            startService(Intent(this, AirPlayService::class.java))
        }
    }

    private fun _syncLocalNetwork(requested: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
        val p = Manifest.permission.ACCESS_LOCAL_NETWORK
        val prev = viewModel.localNetwork.value
        val now = when {
            hasLocalNetwork() -> LocalNetworkAccess.GRANTED
            shouldShowRequestPermissionRationale(p) -> LocalNetworkAccess.ASK
            requested || prev == LocalNetworkAccess.SETTINGS -> LocalNetworkAccess.SETTINGS
            else -> LocalNetworkAccess.ASK
        }
        viewModel.setLocalNetwork(now)
        if (now == LocalNetworkAccess.GRANTED && prev != LocalNetworkAccess.GRANTED) _autoStart()
    }

    private fun _requestLocalNetwork() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
        if (viewModel.localNetwork.value == LocalNetworkAccess.SETTINGS) {
            startActivity(appSettingsIntent())
        } else {
            permissions.launch(arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK))
        }
    }

    // "When AirPlay stops": one action per ended session, though both collectors may see it
    private fun _afterSession(svc: AirPlayService, ended: Long, openedForIt: Boolean) {
        // a new sender may have started before this ran
        if (ended == _handledEnd || svc.sessionOpen) return
        // the picture ended just now: Android must not keep this screen as a black small window when it leaves
        viewModel.updateFromService()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && _pipSupported) setPictureInPictureParams(_pipParams())
        when (viewModel.pref(Prefs.AFTER_SESSION).value) {
            Prefs.PREVIOUS -> if (openedForIt) moveTaskToBack(true) else return
            Prefs.HOME -> if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isInPip.value) _goHome() else return
            else -> return
        }
        _handledEnd = ended
    }

    // home intent from upstream PR #85 (by philsaino); here only while the receiver screen is shown
    private fun _goHome() {
        try {
            // NO_USER_ACTION: skip onUserLeaveHint, which would enter PiP on Android < 12
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
        } catch (e: Exception) {
            Log.w("MainActivity", "Failed to open the home screen after the session", e)
        }
    }

    private fun _noteLaunchIntent(intent: Intent) {
        // Recents replays the old launch intent: its session has ended, so it must not close the screen again
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val session = intent.getLongExtra(AirPlayService.EXTRA_LAUNCHED_FOR_SESSION, 0L)
        if (session != 0L && !_resumedSinceStop) _dismissAfterSession.value = session
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // only a config change keeps the mark: after process death the service and its session ids are new
        if (isChangingConfigurations) outState.putLong(KEY_DISMISS_AFTER_SESSION, _dismissAfterSession.value)
    }

    override fun onResume() {
        super.onResume()
        Telemetry.used()
        _resumedSinceStop = true
    }

    override fun onStart() {
        super.onStart()
        service?.screenShown = true
        _syncLocalNetwork()
        _refreshForeground()
    }

    private val _pipSupported by lazy { hasPip() }

    fun enterPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !_pipSupported) return
        enterPictureInPictureMode(_pipParams())
    }

    private fun _pipParams(): PictureInPictureParams {
        val aspect = if (viewModel.videoPlaybackActive.value) viewModel.videoPlaybackAspect.value
            else viewModel.videoAspect.value
        val rational = Rational((aspect * 1000).toInt().coerceIn(1, 2390), 1000)
        val builder = PictureInPictureParams.Builder().setAspectRatio(rational)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(_shouldAutoPip())
        }
        return builder.build()
    }

    // only with a picture: music would be a black window
    private fun _shouldAutoPip(): Boolean =
        viewModel.serverState.value == AirPlayService.ServerState.RUNNING &&
            viewModel.connectionCount.value > 0 &&
            (viewModel.mirroringActive.value || viewModel.videoPlaybackActive.value)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        _noteLaunchIntent(intent)
        _turnScreenOn(intent.getBooleanExtra(AirPlayService.EXTRA_AUTO_LAUNCH, false))
    }

    // Only service launches wake the screen. HDMI-CEC wake depends on the TV box.
    private fun _turnScreenOn(on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setTurnScreenOn(on)
        } else {
            @Suppress("DEPRECATION")
            if (on) window.addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        // Android 9 ignores the above when the app is already open: the video then plays behind the screen saver.
        // isInteractive is no help, it is true during the screen saver. Without effect from Android 15: needs a special permission.
        if (on) {
            @Suppress("DEPRECATION")
            getSystemService(PowerManager::class.java).newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "$packageName:airplay-wake"
            ).acquire(3_000L)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // While the fullscreen mirror view is shown, send remote-control keys back to the iPhone (DACP) before the UI sees them.
        // OK/ENTER on a focused fullscreen control (PiP, exit) activates it instead of toggling play/pause.
        val okKey = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER ||
            event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (viewModel.mirrorFullscreen && !(okKey && viewModel.mirrorControlFocused) &&
            service?.handleMirrorRemoteKey(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && _shouldAutoPip()) enterPip()
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        isInPip.value = inPip
    }

    // an iPhone or iPad closes its connection while the user types the PIN, and perhaps before the user answers a question
    private val _inUse get() = viewModel.connectionCount.value > 0 || viewModel.pinCode.value != null || viewModel.question.value != null

    override fun onStop() {
        super.onStop()
        service?.screenShown = false
        _resumedSinceStop = false
        if (!isChangingConfigurations && !isInPip.value) _dismissAfterSession.value = 0L
        // Google's rule TV-NP: a film stops when the user leaves the app. Music goes on.
        if (!isChangingConfigurations && isTvDevice()) viewModel.setVideoPlaying(false)
        // never stop mid-session
        if (!viewModel.pref(Prefs.RUN_IN_BACKGROUND).value && !isChangingConfigurations &&
            viewModel.serverState.value == AirPlayService.ServerState.RUNNING && !_inUse) {
            viewModel.stopServer()
        }
        // here and not in the settings: the change closes this screen
        if (!isChangingConfigurations && !_inUse) {
            applyAppIcon(viewModel.pref(Prefs.APP_ICON).value, viewModel.pref(Prefs.APP_ICON_MINIMAL).value)
        }
    }

    override fun onDestroy() {
        service?.let {
            if (it.logCallback === logCallback) it.logCallback = null
            if (it.pinCallback === pinCallback) it.pinCallback = null
        }
        unbindService(connection)
        super.onDestroy()
    }

    private companion object {
        const val KEY_DISMISS_AFTER_SESSION = "dismiss_after_session"
    }
}
