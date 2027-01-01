package io.github.jqssun.airplay

import android.content.SharedPreferences
import android.media.MediaFormat
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

sealed class Pref<T : Any>(val key: String, val def: T, val restart: Boolean) {
    abstract fun parse(s: String): T?
    open fun valid(v: T) = true
    protected abstract fun SharedPreferences.load(): T
    protected abstract fun SharedPreferences.Editor.store(v: T)

    fun read(p: SharedPreferences): T = p.load().takeIf(::valid) ?: def
    fun write(p: SharedPreferences, v: T): Boolean = valid(v).also { if (it) p.edit { store(v) } }
}

class BoolPref(key: String, def: Boolean, restart: Boolean) : Pref<Boolean>(key, def, restart) {
    override fun parse(s: String) = s.toBooleanStrictOrNull()
    override fun SharedPreferences.load() = getBoolean(key, def)
    override fun SharedPreferences.Editor.store(v: Boolean) { putBoolean(key, v) }
}

class IntPref(key: String, def: Int, val range: IntRange, restart: Boolean) : Pref<Int>(key, def, restart) {
    override fun parse(s: String) = s.toIntOrNull()
    override fun valid(v: Int) = v in range
    override fun SharedPreferences.load() = getInt(key, def)
    override fun SharedPreferences.Editor.store(v: Int) { putInt(key, v) }
}

class StrPref(key: String, def: String, restart: Boolean, private val check: (String) -> Boolean) : Pref<String>(key, def, restart) {
    override fun parse(s: String) = s
    override fun valid(v: String) = check(v)
    override fun SharedPreferences.load() = getString(key, def) ?: def
    override fun SharedPreferences.Editor.store(v: String) { putString(key, v) }
}

operator fun <T : Any> SharedPreferences.get(p: Pref<T>): T = p.read(this)

fun SharedPreferences.changes(): Flow<String> = callbackFlow {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key != null) trySend(key) }
    registerOnSharedPreferenceChangeListener(listener)
    awaitClose { unregisterOnSharedPreferenceChangeListener(listener) }
}

fun <T> SharedPreferences.observe(read: SharedPreferences.() -> T): Flow<T> =
    changes().map { read() }.onStart { emit(read()) }.distinctUntilChanged()

object Prefs {
    const val NAME = "settings"
    const val AUTO = "auto"; const val ON = "on"; const val OFF = "off"
    const val PORTRAIT = "portrait"; const val LANDSCAPE = "landscape"
    const val LIGHT = "light"; const val DARK = "dark"; const val BLACK = "black"
    const val FALLBACK_MAC_ADDRESS = "fallback_mac_address"
    // restarts after a crash, each less than a minute after the start before it
    const val RESTARTS = "restarts"
    val ADAPTIVE_PERCENTILES = intArrayOf(80, 85, 90, 95, 99)
    private val COLOR = Regex("#[0-9A-Fa-f]{6}")
    private val SIZE = Regex("[1-9]\\d{0,4}x[1-9]\\d{0,4}")

    private val _all = mutableListOf<Pref<*>>()
    val all: Map<String, Pref<*>> by lazy { _all.associateBy { it.key } }

    private fun bool(key: String, def: Boolean, restart: Boolean = false) =
        BoolPref(key, def, restart).also(_all::add)
    private fun int(key: String, def: Int, range: IntRange, restart: Boolean = false) =
        IntPref(key, def, range, restart).also(_all::add)
    private fun str(key: String, def: String, restart: Boolean = false, check: (String) -> Boolean = { true }) =
        StrPref(key, def, restart, check).also(_all::add)
    private fun tri(key: String, restart: Boolean = false) = str(key, AUTO, restart) { it in setOf(AUTO, ON, OFF) }

    fun forced(v: String) = when (v) { ON -> true; OFF -> false; else -> null }

    // blank uses the device name
    val SERVER_NAME = str("server_name", "", restart = true)
    val SERVER_PORT = int("server_port", 7000, 1..65535, restart = true)
    val AUTO_START = bool("auto_start", true)
    val BOOT_AUTO_START = bool("boot_auto_start", true)
    // Take audio focus when a sender starts to play, so music already playing (Spotify...) pauses.
    val PAUSE_OTHER_AUDIO = bool("pause_other_audio", true)
    val RUN_IN_BACKGROUND = bool("run_in_background", true)
    val H265 = tri("h265", restart = true)
    val ENFORCE_SDR = bool("enforce_sdr", true, restart = true)
    val KEY_ALLOW_FRAME_DROP = bool(MediaFormat.KEY_ALLOW_FRAME_DROP, true, restart = true)
    val KEY_PRIORITY = bool(MediaFormat.KEY_PRIORITY, true, restart = true)
    val LOW_LATENCY = bool("low_latency", false)
    val OPERATING_RATE = tri("operating_rate", restart = true)
    val SCHEDULED_OUTPUT_BUFFER_RELEASE = bool("scheduled_output_buffer_release", false, restart = true)
    // audio-only streams: play at sender timestamps instead of on arrival
    val AUDIO_SYNC = bool("audio_sync", true)
    // extra delay after sender timestamps, used only when AUDIO_SYNC is on
    val AUDIO_SYNC_OFFSET_MS = int("audio_sync_offset_ms", 250, 0..1000)
    val AUDIO_AUTO_BUFFER = bool("audio_auto_buffer", true)
    // fixed cushion ms, used only when AUDIO_AUTO_BUFFER is off
    val AUDIO_CUSHION_MS = int("audio_cushion_ms", 40, 1..1000)
    // slider step 0..4 mapping to arrival-delay percentile the cushion targets;
    // lower = less latency, higher = more stable
    val AUDIO_ADAPTIVE_STEP = int("audio_adaptive_step", 3, ADAPTIVE_PERCENTILES.indices)
    val OBOE_BUFFER_FRAMES = int("oboe_buffer_frames", 0, 0..8192)
    val ALAC_ENABLED = bool("alac_enabled", false, restart = true)
    val FORCE_SW_ALAC = bool("force_sw_alac", true)
    val FORCE_SW_AAC = bool("force_sw_aac", false)
    val AAC_ENABLED = bool("aac_enabled", true, restart = true)
    // on: sender volume drives receiver volume; off: volume = receiver volume x sender volume
    val SYNC_CLIENT_VOLUME = bool("sync_client_volume", true)
    val REMOTE_KEYS_TO_SENDER = bool("remote_keys_to_sender", true)
    val RESOLUTION = str("resolution", AUTO, restart = true) { it in setOf(AUTO, PORTRAIT, LANDSCAPE) || SIZE.matches(it) }
    val MAX_FPS = int("max_fps", 60, 1..Int.MAX_VALUE, restart = true)
    val OVERSCANNED = bool("overscanned", false, restart = true)
    // auto follows the system; manual override for devices that never report dark mode (e.g. Fire OS)
    val THEME = str("theme", AUTO) { it in setOf(AUTO, LIGHT, DARK, BLACK) }
    val ACCENT = str("accent_color", "#1F8A85") { COLOR.matches(it) }
    const val PLAY = "play"; const val SUN = "sun"
    val APP_ICONS = listOf(PLAY, SUN, LIGHT, DARK)
    val APP_ICON = str("app_icon", PLAY) { it in APP_ICONS }
    // without the name; only the banner of a TV has it
    val APP_ICON_MINIMAL = bool("app_icon_minimal", false)
    val REQUIRE_PIN = bool("require_pin", false, restart = true)
    // on: a sender that typed the PIN is accepted until its session ends, and is not stored
    val PIN_EACH_TIME = bool("pin_each_time", false, restart = true)
    val ALLOW_NEW_CONN = bool("allow_new_conn", true, restart = true)
    val AUDIO_LATENCY_MS = int("audio_latency_ms", -1, -1..1000, restart = true)
    // holds back airplay video (hls) frames to match sound that arrives late downstream, e.g. hdmi arc soundbars
    val VIDEO_AV_OFFSET_MS = int("video_av_offset_ms", 0, 0..1000)
    val DEBUG_ENABLED = bool("debug_enabled", false)
    val DEVELOPER_OPTIONS = bool("developer_options", false)
    val BENCHMARK_LOG = bool("benchmark_log", false, restart = true)
    val IDLE_PREVIEW = bool("idle_preview", false)
    val AUTO_FULLSCREEN = bool("auto_fullscreen", true)
    // where the TV music screen puts the cover; SWAP protects OLED screens against burn-in
    const val LEFT = "left"; const val RIGHT = "right"; const val SWAP = "swap"
    val COVER_SIDE = str("cover_side", LEFT) { it in setOf(LEFT, RIGHT, SWAP) }
    // the music screens continue the edge colour of the cover; off: always a darker area with a clear edge
    val BLEND_COVER = bool("blend_cover", true)
    val KEEP_SCREEN_ON = bool("keep_screen_on", true)
    val ADVERTISE_VIDEO = bool("advertise_video", true, restart = true)
    val ADVERTISE_MIRRORING = bool("advertise_mirroring", true, restart = true)
    val ADVERTISE_AUDIO = bool("advertise_audio", true, restart = true)
    val LAUNCH_ON_CONNECT = bool("launch_on_connect", true)
    // the start screen names the missing permission for it, until the user closes that line
    val ASK_OVERLAY = bool("ask_overlay", true)
    // what the receiver screen does when the last sender disconnects
    const val PREVIOUS = "previous"; const val HOME = "home"; const val STAY = "stay"
    val AFTER_SESSION = str("after_session", PREVIOUS) { it in setOf(PREVIOUS, HOME, STAY) }
    val USB_ONLY = bool("usb_only", false, restart = true)
    // answer mDNS in the app, on one LAN link and IPv4 only, instead of NsdManager
    val OWN_MDNS = bool("own_mdns", false, restart = true)
    val USAGE_STATS = bool("usage_stats", false)
    val CRASH_REPORTS = bool("crash_reports", false)
    // the day of the last usage message, as 2026-12-23
    val USAGE_DAY = str("usage_day", "")
    // when the user answered, and to which text; empty: not asked yet
    val TELEMETRY_CHOICE = str("telemetry_choice", "")
    val UPDATE_NOTICE = bool("update_notice", false)
    // the day of the last question to GitHub, as 2026-12-23, and the version in its last valid answer
    val UPDATE_DAY = str("update_day", "")
    val UPDATE_VERSION = str("update_version", "") { it.isEmpty() || Updates.VERSION.matches(it) }
    val UPDATE_SKIPPED = str("update_skipped", "")
}
