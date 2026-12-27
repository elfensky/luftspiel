package io.github.jqssun.airplay.renderer

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import java.util.Locale

// rate is 0 while buffering; speed is the configured rate regardless of pause state
// native reads senderRate, overlay reads playWhenReady + speed + skipSilence
data class PlaybackSnapshot(
    val position: Float,
    val duration: Float,
    val rate: Float,
    val ready: Boolean,
    val playWhenReady: Boolean,
    val speed: Float = 1f,
    val skipSilence: Boolean = false,
    val buffering: Boolean = false,
    val ended: Boolean = false,
) {
    // a load after a seek is not a pause: a sender that polls rate 0 pauses itself (Kodi also reports 1 while caching)
    val senderRate get() = if (buffering && playWhenReady && ready) speed else rate
}

// exoplayer calls stay on the main thread; native only reads the onPlaybackInfo snapshot
class AirPlayVideoPlayer(
    private val context: Context,
    // tests pass a player that plays fake media on a fake clock; null builds the real player in play()
    private val buildPlayer: ((Context) -> ExoPlayer)? = null,
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var pendingSurface: Surface? = null
    private var _retriedWithH264 = false
    private var clientGain = 1f

    // lip sync: how far to hold frames back behind the audio clock; read live, so changes apply mid-playback
    @Volatile var avOffsetMs: Int = 0

    private val mediaHttp by lazy {
        OkHttpClient.Builder()
            // CLEARTEXT: an HTTPS playlist may list plain-HTTP segments; redirects between HTTP and HTTPS stay off
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
            .followSslRedirects(false)
            .build()
    }

    // the name that an Apple TV sends: some sites refuse a browser, and also an iPhone, with HTTP 412 or 404
    @androidx.annotation.OptIn(UnstableApi::class)
    internal fun httpsMedia() = OkHttpDataSource.Factory(mediaHttp)
        .setUserAgent("AppleCoreMedia/1.0.0.22K557 (Apple TV; U; CPU OS 18_2 like Mac OS X; en_us)")

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun mediaSourceFactory(location: String): DefaultMediaSourceFactory {
        // One HTTP/2-capable stack for HTTPS media on every CDN host.
        // Other sources retain the pre-existing platform path (including the local AirPlay relay).
        if (!android.net.Uri.parse(location).scheme.equals("https", ignoreCase = true)) {
            return DefaultMediaSourceFactory(context)
        }
        return DefaultMediaSourceFactory(context)
            .setDataSourceFactory(DefaultDataSource.Factory(context, httpsMedia()))
    }

    private fun tokenTimeState(uri: android.net.Uri?): String {
        if (uri == null || !uri.isHierarchical) return "unavailable"
        val expires = listOf("validto", "expires", "exp")
            .firstNotNullOfOrNull { uri.getQueryParameter(it)?.toLongOrNull() }
        return expires?.let { if (it >= System.currentTimeMillis() / 1000) "current" else "expired" }
            ?: "unavailable"
    }


    var onPlaybackInfo: ((PlaybackSnapshot) -> Unit)? = null
    var onVideoSize: ((width: Int, height: Int, aspect: Float) -> Unit)? = null
    /** Title, artist and cover from the stream, when it has them; soundOnly: the stream has no picture. */
    var onMedia: ((metadata: MediaMetadata, soundOnly: Boolean) -> Unit)? = null
    var onEnded: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    // from play() until the timeline is known
    @Volatile private var _opening: android.net.Uri? = null

    // a wrong or expired address stays wrong, and the sender waits for the answer to /play: no 3 s of retries.
    // Later errors keep them: a live playlist can be absent for a moment.
    @androidx.annotation.OptIn(UnstableApi::class)
    private val _loadErrors = object : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val status = (info.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            return if (status in GONE && info.loadEventInfo.dataSpec.uri == _opening) C.TIME_UNSET
                else super.getRetryDelayMsFor(info)
        }
    }

    private val _reportTick = object : Runnable {
        override fun run() {
            _reportPlaybackInfo()
            mainHandler.postDelayed(this, REPORT_INTERVAL_MS)
        }
    }

    private val _listener = object : Player.Listener {
        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            if (_retryAsHls(error)) return
            // Only error codes, HTTP status and exception types: never log signed
            // media URLs, cookies, headers, response bodies or exception messages.
            val causes = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
            val httpError = causes.filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()
            val status = httpError?.responseCode
            val failed = httpError?.dataSpec?.uri
            val last = failed?.lastPathSegment?.lowercase(Locale.ROOT).orEmpty()
            val stage = when {
                last == "master.m3u8" -> "master_playlist"
                last.endsWith(".m3u8") -> "media_playlist"
                last.endsWith(".ts") || last.endsWith(".m4s") || last.endsWith(".mp4") -> "media_segment"
                else -> "other"
            }
            val host = failed?.host?.takeIf { it.matches(Regex("[A-Za-z0-9.-]{1,253}")) } ?: "unknown"
            val summary = "AirPlay Video error: ${error.errorCodeName} (${error.errorCode})" +
                (status?.let { "; HTTP $it" } ?: "") +
                "; stage=" + stage + "; host=" + host + "; token=" + tokenTimeState(failed) +
                "; causes=" + causes.map { it.javaClass.simpleName }.distinct().joinToString(" > ")
            Log.w(TAG, summary)
            onError?.invoke(summary)
            // Decoder errors (4xxx): many streams offer HEVC at high frame rates that TV box decoders
            // reject, next to H.264 variants they play fine. Retry once preferring H.264 before giving up.
            val p = player
            if (p != null && !_retriedWithH264 && error.errorCode in 4000..4999) {
                _retriedWithH264 = true
                Log.i(TAG, "retrying with H.264 preferred")
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setPreferredVideoMimeTypes(androidx.media3.common.MimeTypes.VIDEO_H264)
                    .build()
                p.prepare()
                return
            }
            onEnded?.invoke()
        }
        override fun onPlaybackStateChanged(state: Int) {
            // At the end of the media, hold instead of ending the session, and let the
            // sender decide what happens next. The native side tells it with the event
            // itemPlayedToEnd: Plex starts the next song only after this event.
            //
            // Why not end it: onEnded sets the finished sentinel (duration -1, see
            // _stopInternal). UxPlay answers the sender's next GET /playback-info by closing
            // the connection and resetting with RESET_TYPE_HLS_SHUTDOWN
            // (http_handler_playback_info in UxPlay's lib/http_handlers.h), and iOS then
            // drops the whole mirroring session.
            //
            // What the sender asks for: before playback it sends
            // PUT /setProperty?actionAtItemEnd with a value of AVPlayer's enum. UxPlay accepts
            // the property but doesn't act on it (http_handler_set_property, same file).
            // Apple's AVFoundation header (AVPlayer.h, AVPlayerActionAtItemEnd):
            //   AVPlayerActionAtItemEndPause = 1: "when an AVPlayerItem reaches its end time the
            //   player will automatically pause (which is to say, the player's rate will
            //   automatically be set to 0)."
            //   AVPlayerActionAtItemEndNone = 2: "the player will take no action".
            // Holding matches both: the sender's polls see position == duration at rate 0.
            //
            // What happens next is up to the sender. A looping web <video>, for example,
            // restarts itself, in WebKit's HTMLMediaElement::handlePlaybackPositionChanged
            // (Source/WebCore/html/HTMLMediaElement.cpp): "If the media element has a loop
            // attribute specified ... then seek to the earliest possible position of the
            // media resource".
            //
            // Observation, no official doc available (iOS 27, web <video> in full screen):
            // the iPhone sends actionAtItemEnd = 1. WebKit doesn't set it, so it is presumably
            // AVPlayer's own default. A loop's seek arrives as /scrub?position=0 followed by
            // /rate?value=1. When the user leaves full screen, the iPhone sends /stop, which
            // ends the video session, and iOS then resumes mirroring.
            if (state == Player.STATE_ENDED) _reportPlaybackInfo()
        }
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            // duration is usually established here (esp. hls): report so the held /play releases
            _reportPlaybackInfo()
        }
        override fun onTracksChanged(tracks: Tracks) = _reportMedia()
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = _reportMedia()
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.height == 0) return
            val width = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt()
            onVideoSize?.invoke(width, videoSize.height, width.toFloat() / videoSize.height)
        }
    }

    // ExoPlayer finds HLS by the .m3u8 extension only; some sites send a playlist URL without it.
    // The retried item has a MIME type, so this cannot loop.
    private fun _retryAsHls(error: PlaybackException): Boolean {
        val p = player ?: return false
        val item = p.currentMediaItem ?: return false
        if (error.errorCode != PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            item.localConfiguration?.mimeType != null) return false
        Log.i(TAG, "unknown container, retrying as HLS")
        p.setMediaItem(item.buildUpon().setMimeType(MimeTypes.APPLICATION_M3U8).build(), p.currentPosition.coerceAtLeast(0))
        p.prepare()
        return true
    }

    fun play(location: String, startPositionSeconds: Float) = mainHandler.post {
        // recycling must not report the stopped sentinel: senders poll right after /play
        _stopInternal(reportStopped = false)
        _retriedWithH264 = false
        val address = MediaItem.fromUri(location)
        _opening = address.localConfiguration?.uri
        // Decoder fallback: if the preferred decoder fails to start, try the next one for the format.
        @androidx.annotation.OptIn(UnstableApi::class)
        val renderers = _renderersFactory().setEnableDecoderFallback(true)
        val p = (buildPlayer?.invoke(context)
            ?: ExoPlayer.Builder(context, renderers).setMediaSourceFactory(mediaSourceFactory(location).setLoadErrorHandlingPolicy(_loadErrors)).build()).also {
            it.addListener(_listener)
            pendingSurface?.let { s -> it.setVideoSurface(s) }
            it.volume = clientGain
        }
        player = p
        p.setMediaItem(address, (startPositionSeconds * 1000).toLong())
        p.playWhenReady = true
        p.prepare()
        onPlaybackInfo?.invoke(PlaybackSnapshot(startPositionSeconds, 0f, 0f, false, true))
        mainHandler.postDelayed(_reportTick, REPORT_INTERVAL_MS)
    }

    // reported until the posted seek runs: a paused iOS sender checks its seek once, and an old position leaves it waiting
    @Volatile private var _pendingSeekS = -1f

    fun scrub(positionSeconds: Float) {
        _pendingSeekS = positionSeconds
        mainHandler.post {
            player?.seekTo((positionSeconds * 1000).toLong())
            if (_pendingSeekS == positionSeconds) _pendingSeekS = -1f
            _reportPlaybackInfo()
        }
    }

    // coalesces the seek spam from drag-seeking
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun setScrubbing(enabled: Boolean) = mainHandler.post {
        player?.isScrubbingModeEnabled = enabled
    }

    fun setRate(rate: Float) = mainHandler.post {
        val p = player ?: return@post
        if (rate <= 0f) {
            p.playWhenReady = false
        } else {
            p.playbackParameters = PlaybackParameters(rate.coerceAtLeast(0.1f))
            p.playWhenReady = true
        }
    }

    // local-only: the sender self-syncs from its next /playback-info poll
    fun setPlaying(playing: Boolean) = mainHandler.post {
        player?.playWhenReady = playing
    }

    // local speed toggle: unlike setRate it must not resume a paused player
    fun setSpeed(speed: Float) = mainHandler.post {
        player?.playbackParameters = PlaybackParameters(speed.coerceAtLeast(0.1f))
    }

    // linear, unity unless sender volume isn't synced to receiver
    fun setClientGain(gain: Float) = mainHandler.post {
        clientGain = gain
        player?.volume = gain
    }

    fun setSkipSilence(enabled: Boolean) = mainHandler.post {
        player?.skipSilenceEnabled = enabled
    }

    fun seekBy(deltaMs: Long) = mainHandler.post {
        val p = player ?: return@post
        var target = (p.currentPosition + deltaMs).coerceAtLeast(0)
        val duration = p.duration
        if (duration != C.TIME_UNSET) {
            target = target.coerceAtMost(duration)
        }
        p.seekTo(target)
    }

    fun setSurface(surface: Surface) = mainHandler.post {
        pendingSurface = surface
        player?.setVideoSurface(surface)
    }

    // no-op if a newer surface already replaced this one
    fun clearSurface(surface: Surface) = mainHandler.post {
        if (pendingSurface !== surface) return@post
        pendingSurface = null
        player?.setVideoSurface(null)
    }

    fun stop() = mainHandler.post { _stopInternal(reportStopped = true) }

    private fun _stopInternal(reportStopped: Boolean) {
        mainHandler.removeCallbacks(_reportTick)
        player?.let {
            it.removeListener(_listener)
            it.release()
        }
        player = null
        // duration=-1 is the "video finished" sentinel for the playback-info handler
        if (reportStopped) {
            onPlaybackInfo?.invoke(PlaybackSnapshot(0f, -1f, 0f, false, false))
        }
    }

    private fun _reportMedia() {
        val p = player ?: return
        val tracks = p.currentTracks
        // nothing is loaded yet, so it is not known if a picture comes
        if (tracks.isEmpty) return
        onMedia?.invoke(p.mediaMetadata, tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.containsType(C.TRACK_TYPE_VIDEO))
    }

    private fun _reportPlaybackInfo() {
        val p = player ?: return
        val durationMs = p.duration
        // the lip sync offset makes the start of a video negative
        val position = _pendingSeekS.takeIf { it >= 0f } ?: (p.currentPosition.coerceAtLeast(0) / 1000f)
        // 0 = live/unknown (TIME_UNSET); a real value only exists for vod
        val duration = if (durationMs == C.TIME_UNSET) 0f else durationMs / 1000f
        val rate = if (p.playWhenReady && p.playbackState == Player.STATE_READY) p.playbackParameters.speed else 0f
        // readyToPlay = the timeline is established, NOT exoplayer's buffering state: for vod that means the duration is known; for live there is no duration so being playable is enough. the sender holds its timeline (and /play) until this, so it must not go true early
        val ready = if (p.isCurrentMediaItemLive) p.playbackState == Player.STATE_READY
                    else durationMs != C.TIME_UNSET
        if (ready) _opening = null
        onPlaybackInfo?.invoke(
            PlaybackSnapshot(
                position = position,
                duration = duration,
                rate = rate,
                ready = ready,
                playWhenReady = p.playWhenReady,
                speed = p.playbackParameters.speed,
                skipSilence = p.skipSilenceEnabled,
                buffering = p.playbackState == Player.STATE_BUFFERING,
                ended = p.playbackState == Player.STATE_ENDED,
            )
        )
    }

    // video frames are released against the audio clock, so reporting audio as behind holds the picture back
    @androidx.annotation.OptIn(UnstableApi::class)
    private fun _renderersFactory() = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink? = super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
            ?.let { OffsetAudioSink(it) { avOffsetMs * 1000L } }
    }

    companion object {
        private const val TAG = "AirPlayVideoPlayer"
        private const val REPORT_INTERVAL_MS = 250L
        private val GONE = setOf(403, 404, 410)
    }
}

// only shifts the reported position; the renderer clamps backward steps, so raising the offset mid-play
// holds the picture until audio catches up and lowering it drops frames to catch up
@UnstableApi
internal class OffsetAudioSink(sink: AudioSink, private val offsetUs: () -> Long) : ForwardingAudioSink(sink) {
    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val positionUs = super.getCurrentPositionUs(sourceEnded)
        if (positionUs == AudioSink.CURRENT_POSITION_NOT_SET) return positionUs
        // the position is media time, the delay of the speaker is real time
        return positionUs - (offsetUs() * playbackParameters.speed).toLong()
    }
}
