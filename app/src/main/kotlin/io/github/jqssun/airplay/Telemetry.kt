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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Usage statistics (Umami) and crash reports (GlitchTip). Both are off until the user turns them on.
 * docs/privacy.md lists every field that leaves the device: change it together with this file.
 */
object Telemetry {
    private const val TAG = "Telemetry"
    private const val DAY_MS = 86_400_000L
    // raise it when the text of the question changes
    private const val TEXT_VERSION = 1

    // a field: Android holds the listeners of the settings weakly, so a local scope stops at the next garbage collection
    private val io = CoroutineScope(Dispatchers.IO)
    private val http by lazy { OkHttpClient() }
    private var device = "mobile"
    internal var umamiUrl = BuildConfig.UMAMI_URL
    internal var umamiWebsite = BuildConfig.UMAMI_WEBSITE
    private var usage = false
    // one run of the app on one day; never stored
    private var visitor = UUID.randomUUID()
    private var visitorDay = 0L

    fun start(app: Application) {
        val prefs = app.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        device = if (app.isTvDevice()) "tv" else "mobile"
        // not in the flow below: a crash directly after the start must count too
        crashReports(app, prefs[Prefs.CRASH_REPORTS])
        prefs.observe { this[Prefs.CRASH_REPORTS] }.onEach { crashReports(app, it) }.launchIn(io)
        prefs.observe { this[Prefs.USAGE_STATS] }.onEach(::usageStats).launchIn(io)
    }

    /** Keeps the time and the version of the question with the answer, as proof of the consent. */
    fun choose(prefs: SharedPreferences, usage: Boolean, crashes: Boolean) {
        Prefs.USAGE_STATS.write(prefs, usage)
        Prefs.CRASH_REPORTS.write(prefs, crashes)
        Prefs.TELEMETRY_CHOICE.write(prefs, "text $TEXT_VERSION, ${System.currentTimeMillis()}")
    }

    fun screen(name: String) = send("/$name", null)

    fun event(name: String) = send("/", name)

    @Synchronized
    internal fun usageStats(on: Boolean) {
        if (usage && !on) {
            http.dispatcher.cancelAll()
            visitorDay = 0
        }
        usage = on
    }

    // one lock with "off", so that nothing slips through after it
    @Synchronized
    private fun send(path: String, event: String?) {
        if (!usage) return
        val body = payload(path, event).toString()
        if (umamiWebsite.isEmpty()) {
            Log.d(TAG, "not sent, this build has no website ID: $body")
            return
        }
        // no queue: what fails is lost, so nothing can go out after the user turned it off
        http.newCall(
            Request.Builder().url(umamiUrl)
                // Umami drops a request that does not look like a browser
                .header("User-Agent", "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE}) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36")
                .post(body.toRequestBody("application/json".toMediaType())).build()
        ).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {}
            override fun onResponse(call: Call, response: Response) = response.close()
        })
    }

    internal fun payload(path: String, event: String?, now: Long = System.currentTimeMillis()): JSONObject {
        if (now / DAY_MS != visitorDay) {
            visitorDay = now / DAY_MS
            visitor = UUID.randomUUID()
        }
        val payload = JSONObject()
            .put("website", umamiWebsite).put("hostname", "luftspiel.app").put("url", path)
            .put("tag", BuildConfig.VERSION_NAME).put("os", "Android ${Build.VERSION.RELEASE}").put("device", device)
            // Umami then uses neither the real address nor the place that belongs to it
            .put("ip", "127.0.0.1").put("id", visitor.toString())
        if (event != null) payload.put("name", event)
        return JSONObject().put("type", "event").put("payload", payload)
    }

    internal fun crashReports(app: Application, on: Boolean, dsn: String = BuildConfig.GLITCHTIP_DSN) {
        if (on) {
            if (dsn.isEmpty()) Log.d(TAG, "no crash reports, this build has no DSN")
            else if (!Sentry.isEnabled()) SentryAndroid.init(app) { o ->
                o.dsn = dsn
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
        if (Sentry.isEnabled()) {
            // "off" must not first send what waits
            Sentry.getCurrentScopes().options.run { shutdownTimeoutMillis = 0; flushTimeoutMillis = 0 }
            Sentry.close()
        }
        // a crash from before "off" must not go out after a later "on"
        File(app.cacheDir, "sentry").deleteRecursively()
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
