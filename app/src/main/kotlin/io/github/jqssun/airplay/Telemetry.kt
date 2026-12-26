package io.github.jqssun.airplay

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import io.github.jqssun.airplay.ui.isTvDevice
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.android.core.SentryAndroid
import io.sentry.protocol.Device
import io.sentry.protocol.OperatingSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Usage statistics (Umami) and crash reports (GlitchTip). Both are off until the user turns them on.
 * docs/privacy.md lists every field that leaves the device: change it together with this file.
 */
object Telemetry {
    private const val TAG = "Telemetry"
    // raise it when the text of the question changes
    private const val TEXT_VERSION = 2
    private const val ASK_AGAIN = "ask again, "

    // a field: Android holds the listeners of the settings weakly, so a local scope stops at the next garbage collection
    private val io = CoroutineScope(Dispatchers.IO)
    private val http by lazy {
        OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun requestHeadersStart(call: Call) = leaves()
        }).build()
    }
    private var device = "mobile"
    internal var umamiUrl = BuildConfig.UMAMI_URL
    internal var umamiWebsite = BuildConfig.UMAMI_WEBSITE
    private var prefs: SharedPreferences? = null
    // the day of the message that is under way
    private var sending = ""
    // the folder of Sentry since the last "on"
    private var crashFolder: File? = null

    fun start(app: Application) {
        val prefs = app.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        this.prefs = prefs
        device = if (app.isTvDevice()) "tv" else "mobile"
        // 1.1.0 asked for other data: a yes to that text is not a yes to this one, so ask again
        if (prefs[Prefs.USAGE_STATS] && prefs[Prefs.TELEMETRY_CHOICE].startsWith("text 1,")) {
            Prefs.USAGE_STATS.write(prefs, false)
            Prefs.TELEMETRY_CHOICE.write(prefs, ASK_AGAIN + prefs[Prefs.TELEMETRY_CHOICE])
        }
        // not in the flow below: a crash directly after the start must count too
        crashReports(app, prefs[Prefs.CRASH_REPORTS])
        prefs.observe { this[Prefs.CRASH_REPORTS] }.onEach { crashReports(app, it) }.launchIn(io)
        prefs.observe { this[Prefs.USAGE_STATS] }.onEach { usageOff(prefs) }.launchIn(io)
    }

    // the old answer stays: it is still the proof for the crash reports
    fun mustAsk(choice: String) = choice.isEmpty() || choice.startsWith(ASK_AGAIN)

    /** Keeps the time and the version of the question with the answer, as proof of the consent. */
    @Synchronized
    fun choose(prefs: SharedPreferences, usage: Boolean, crashes: Boolean) {
        Prefs.USAGE_STATS.write(prefs, usage)
        Prefs.CRASH_REPORTS.write(prefs, crashes)
        Prefs.TELEMETRY_CHOICE.write(prefs, "text $TEXT_VERSION, ${System.currentTimeMillis()}")
        if (usage) used() else usageOff(prefs)
    }

    @Synchronized
    private fun usageOff(prefs: SharedPreferences) {
        if (prefs[Prefs.USAGE_STATS]) return
        if (sending.isNotEmpty()) http.dispatcher.cancelAll()
        Prefs.USAGE_DAY.write(prefs, "")
    }

    /**
     * The user opened the app or plays something. Sends one message for the first use of a day, so that messages
     * count devices without an ID: all of a day, "/month" and "/new" of a month, "/new" since the start.
     */
    @Synchronized
    fun used(now: Long = System.currentTimeMillis()) {
        val prefs = prefs ?: return
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val last = prefs[Prefs.USAGE_DAY]
        // "<=": the clock of a TV box can be behind after a start. A clock that was ahead stops the messages until that day
        if (!prefs[Prefs.USAGE_STATS] || sending.isNotEmpty() || day <= last) return
        val body = payload(if (last.isEmpty()) "/new" else if (last.take(7) != day.take(7)) "/month" else "/day").toString()
        if (umamiWebsite.isEmpty()) {
            Log.d(TAG, "not sent, this build has no website ID: $body")
            return
        }
        sending = day
        http.newCall(
            Request.Builder().url(umamiUrl)
                // Umami drops a request that does not look like a browser; this is what Chrome sends for each device
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36")
                .post(body.toRequestBody("application/json".toMediaType())).build()
        ).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = done(null)
            override fun onResponse(call: Call, response: Response) = response.use { done(if (it.isSuccessful) null else last) }
        })
    }

    // not after the answer: a message can arrive although its answer is late or lost, and must not go out twice
    @Synchronized
    private fun leaves() {
        if (sending.isNotEmpty()) writeDay(sending)
    }

    // without a connection, or when the server refuses, the day stays open and the next use tries again
    @Synchronized
    private fun done(openAgain: String?) {
        sending = ""
        if (openAgain != null) writeDay(openAgain)
    }

    @Synchronized
    private fun writeDay(day: String) {
        prefs?.let { if (it[Prefs.USAGE_STATS]) Prefs.USAGE_DAY.write(it, day) }
    }

    private fun payload(path: String): JSONObject = JSONObject().put("type", "event").put(
        "payload", JSONObject()
            .put("website", umamiWebsite).put("hostname", "luftspiel.app")
            .put("url", path).put("title", "${Build.MANUFACTURER} ${Build.MODEL}").put("os", "Android").put("device", device)
            // Umami then uses neither the real address nor the place that belongs to it
            .put("ip", "127.0.0.1")
            // new for each message: without it, Umami counts all devices as one visitor
            .put("id", UUID.randomUUID().toString())
    )

    internal fun crashReports(app: Application, on: Boolean, dsn: String = BuildConfig.GLITCHTIP_DSN) {
        val folders = app.cacheDir.listFiles { f -> f.isDirectory && f.name.startsWith("sentry") }.orEmpty()
        if (on) {
            if (dsn.isEmpty()) Log.d(TAG, "no crash reports, this build has no DSN")
            else if (!Sentry.isEnabled()) SentryAndroid.init(app) { o ->
                o.dsn = dsn
                // the folder with what waits since the last run, or a new one: "off" blocks the old one
                val folder = folders.firstOrNull() ?: File(app.cacheDir, "sentry-${UUID.randomUUID()}")
                crashFolder = folder
                o.cacheDirPath = folder.path
                o.environment = if (BuildConfig.PLAY) "play" else "full"
                // crashes only: no trail of events, freezes, screens or speed
                o.enableAllAutoBreadcrumbs(false)
                o.maxBreadcrumbs = 0
                o.isAnrEnabled = false
                o.isEnableAutoActivityLifecycleTracing = false
                o.isEnableFramesTracking = false
                o.isEnablePerformanceV2 = false
                o.isEnableAutoSessionTracking = false
                o.isSendClientReports = false
                o.isCollectAdditionalContext = false
                o.setBeforeSend { event, _ -> scrub(event) }
            }
            return
        }
        // a crash from before "off" must not go out after a later "on"
        if (Sentry.isEnabled()) {
            // "off" must not first send what waits
            Sentry.getCurrentScopes().options.run { shutdownTimeoutMillis = 0; flushTimeoutMillis = 0 }
            Sentry.close()
            // Threads of Sentry can still write, and make their folder again. An empty file in its place stops them for
            // good. More than once: they can be faster than the file. With a limit: a full disk can refuse the file
            crashFolder?.let { repeat(100) { _ -> if (!it.isFile) { it.deleteRecursively(); runCatching { it.createNewFile() } } } }
        }
        folders.forEach { if (it.isDirectory) it.deleteRecursively() }
        File(app.filesDir, "INSTALLATION").delete()
    }

    /** Keeps the place in the code, the versions and the model. A message can hold a video address or a title. */
    internal fun scrub(event: SentryEvent) = event.apply {
        user = null; request = null; message = null; serverName = null; transaction = null; logger = null
        breadcrumbs = null; threads = null; tags = null; extras = null; unknown = null; setModules(null)
        contexts.clear()
        contexts.setOperatingSystem(OperatingSystem().apply { name = "Android"; version = Build.VERSION.RELEASE })
        contexts.setDevice(Device().apply { manufacturer = Build.MANUFACTURER; model = Build.MODEL; archs = Build.SUPPORTED_ABIS })
        exceptions?.forEach { e ->
            e.value = null; e.unknown = null
            e.stacktrace?.registers = null
            // the folder of the app has a random name that differs on each device
            e.stacktrace?.frames?.forEach { it.`package` = it.`package`?.fileName(); it.absPath = it.absPath?.fileName(); it.vars = null }
        }
        debugMeta?.images?.forEach { it.codeFile = it.codeFile?.fileName(); it.debugFile = it.debugFile?.fileName() }
    }

    private fun String.fileName() = substringAfterLast('/')
}
