package io.github.jqssun.airplay

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import io.sentry.Hint
import io.sentry.Sentry
import io.sentry.SentryEnvelope
import io.sentry.SentryEvent
import io.sentry.protocol.DebugImage
import io.sentry.protocol.DebugMeta
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

private const val DAY = 86_400_000L

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TelemetryTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val received = LinkedBlockingQueue<String>()
    @Volatile private var delay = 0L
    @Volatile private var status = 200
    private var server = serve(0)
    private fun serve(port: Int) = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0).apply {
        createContext("/") { call ->
            val body = call.requestBody.let { if (call.requestHeaders.getFirst("Content-Encoding") == "gzip") GZIPInputStream(it) else it }
            // before the test sees the message: it can change the next answer at once
            val answer = status
            received += body.readBytes().decodeToString()
            Thread.sleep(delay)
            call.sendResponseHeaders(answer, 2)
            call.responseBody.use { it.write("{}".toByteArray()) }
        }
        start()
    }
    private val dsn = "http://key@127.0.0.1:${server.address.port}/1"

    @After
    fun stop() {
        Telemetry.crashReports(app, false)
        Telemetry.choose(prefs, usage = false, crashes = false)
        server.stop(0)
    }

    @Test
    fun `a report has the place in the code, but not the message or an ID of the device`() {
        Telemetry.crashReports(app, true, dsn)
        Sentry.setUser(io.sentry.protocol.User().apply { id = "SECRET-user" })
        Sentry.addBreadcrumb("SECRET-crumb")
        Sentry.setTag("SECRET-tag", "SECRET")
        Sentry.captureException(IllegalStateException("https://SECRET.example/film.m3u8", IllegalArgumentException("SECRET song")))
        val report = received.poll(20, TimeUnit.SECONDS)!!
        assertTrue(report, "IllegalStateException" in report && "TelemetryTest" in report)
        assertFalse(report, "SECRET" in report)
        val installation = File(app.filesDir, "INSTALLATION").takeIf { it.exists() }?.readText()
        assertFalse(report, installation != null && installation in report)
        listOf("timezone", "boot_time", "locale", "server_name", "\"user\"", "ip_address").forEach { assertFalse("$it in $report", it in report) }
    }

    @Test
    fun `a native report loses the random folder name of this installation`() {
        val lib = "/data/app/~~RANDOM==/ren.lav.luftspiel-RANDOM==/lib/arm64/libraop.so"
        val event = Telemetry.scrub(SentryEvent().apply {
            exceptions = listOf(SentryException().apply {
                type = "SIGSEGV"
                stacktrace = SentryStackTrace(listOf(SentryStackFrame().apply { `package` = lib; absPath = lib; instructionAddr = "0x10" }))
            })
            debugMeta = DebugMeta().apply { images = listOf(DebugImage().apply { codeFile = lib; debugFile = lib; debugId = "id" }) }
        })
        val frame = event.exceptions!!.single().stacktrace!!.frames!!.single()
        assertEquals("libraop.so 0x10", "${frame.`package`} ${frame.instructionAddr}")
        assertEquals("libraop.so", frame.absPath)
        event.debugMeta!!.images!!.single().run { assertEquals("libraop.so libraop.so id", "$codeFile $debugFile $debugId") }
    }

    // At its start, Sentry looks for waiting reports. It deletes a file that is not complete yet, so do not write before that
    private fun onAndReady() {
        Telemetry.crashReports(app, true, dsn)
        Sentry.getCurrentScopes().options.executorService.submit {}.get(20, TimeUnit.SECONDS)
    }

    @Test
    fun `off deletes what waits, and a later on does not send it`() {
        server.stop(0)
        onAndReady()
        Sentry.captureException(IllegalStateException())
        Sentry.flush(5_000)
        assertTrue(left().any { it.name.endsWith(".envelope") })
        Telemetry.crashReports(app, false)
        assertFalse(Sentry.isEnabled())
        assertEquals(emptyList<File>(), left())
        server = serve(server.address.port)
        Telemetry.crashReports(app, true, dsn)
        assertNull(received.poll(3, TimeUnit.SECONDS))
    }

    // all folders, and all files with content
    private fun left() = app.cacheDir.walk().filter { it != app.cacheDir && (it.isDirectory || it.length() > 0) }.toList()

    @Test
    fun `a report that Sentry writes after off does not stay, and a later on does not send it`() {
        server.stop(0)
        onAndReady()
        val old = Sentry.getCurrentScopes().options
        // what a thread of Sentry does that is not ready when "off" comes
        fun lateWrite() = old.envelopeDiskCache.storeEnvelope(SentryEnvelope.from(old.serializer, SentryEvent(IllegalStateException()), null), Hint())
        assertTrue(lateWrite() && left().any { it.name.endsWith(".envelope") })
        Telemetry.crashReports(app, false)
        lateWrite()
        assertEquals(emptyList<File>(), left())
        Telemetry.crashReports(app, true, dsn)
        lateWrite()
        assertEquals(emptyList<File>(), left().filter { it.name.endsWith(".envelope") })
        // the next start of the app
        Sentry.close()
        server = serve(server.address.port)
        Telemetry.crashReports(app, true, dsn)
        assertNull(received.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun `a report waits for the next start, which sends it or deletes it`() {
        server.stop(0)
        fun crashAndEnd() {
            onAndReady()
            Sentry.captureException(IllegalStateException())
            Sentry.flush(5_000)
            Sentry.close()
            assertTrue(left().any { it.name.endsWith(".envelope") })
        }
        // also after an earlier "off"
        Telemetry.crashReports(app, true, dsn)
        Telemetry.crashReports(app, false)
        crashAndEnd()
        server = serve(server.address.port)
        Telemetry.crashReports(app, true, dsn)
        assertTrue("IllegalStateException" in received.poll(20, TimeUnit.SECONDS)!!)
        server.stop(0)
        crashAndEnd()
        // last: start() repeats "off" a moment later, from the flow of the setting
        Telemetry.start(app)
        assertEquals(emptyList<File>(), left())
    }

    @Test
    fun `off does not wait for a slow server, and sends no more reports to it`() {
        delay = 1_000
        Telemetry.crashReports(app, true, dsn)
        repeat(3) { Sentry.captureException(IllegalStateException()) }
        received.poll(20, TimeUnit.SECONDS)!!
        val start = System.nanoTime()
        Telemetry.crashReports(app, false)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("$ms ms", ms < 900)
        assertNull(received.poll(3, TimeUnit.SECONDS))
    }

    private val prefs get() = app.getSharedPreferences(Prefs.NAME, android.content.Context.MODE_PRIVATE)
    private fun date(text: String) = java.text.SimpleDateFormat("yyyy-MM-dd HH", java.util.Locale.US).parse(text)!!.time

    // the page and the text of the next message, or null
    private fun next(seconds: Long = 1) = received.poll(seconds, TimeUnit.SECONDS)?.let { JSONObject(it).getJSONObject("payload") }

    // more than once: the app ignores a use while the message before it waits for its answer
    private fun use(time: String, page: String?): JSONObject? {
        val messages = (1..5).mapNotNull { Telemetry.used(date(time)); next() }
        assertEquals(time, listOfNotNull(page), messages.map { it.getString("url") })
        return messages.firstOrNull()
    }

    private fun usageStart() {
        Telemetry.umamiUrl = "http://127.0.0.1:${server.address.port}/"
        Telemetry.umamiWebsite = "site"
        Telemetry.start(app)
    }

    @Test
    fun `one message per day of use, and its page counts new devices and devices of a month`() {
        usageStart()
        Prefs.USAGE_STATS.write(prefs, true)
        use("2026-12-30 09", "/new")
        use("2026-12-30 23", null)
        use("2026-12-31 00", "/day")
        use("2027-01-02 10", "/month")
        use("2027-01-03 10", "/day")
        // the clock of a TV box is behind until it finds the time
        use("2015-01-01 01", null)
    }

    @Test
    fun `the message has the model, but nothing that connects two messages`() {
        usageStart()
        Prefs.USAGE_STATS.write(prefs, true)
        val first = use("2026-12-30 09", "/new")!!
        assertEquals(setOf("website", "hostname", "url", "title", "os", "device", "ip", "id"), first.keys().asSequence().toSet())
        assertEquals("${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}", first.getString("title"))
        assertEquals("127.0.0.1", first.getString("ip"))
        assertNotEquals(first.getString("id"), use("2026-12-31 09", "/day")!!.getString("id"))
    }

    @Test
    fun `statistics go out only while the switch is on`() {
        usageStart()
        Telemetry.used()
        assertNull(next())
        Telemetry.choose(prefs, usage = true, crashes = false)
        assertEquals("/new", next(20)!!.getString("url"))
        Telemetry.choose(prefs, usage = false, crashes = false)
        assertEquals("", prefs[Prefs.USAGE_DAY])
        Telemetry.used(System.currentTimeMillis() + 3 * DAY)
        assertNull(next())
        assertEquals("", prefs[Prefs.USAGE_DAY])
    }

    @Test
    fun `a message with a late answer does not go out twice`() {
        usageStart()
        Prefs.USAGE_STATS.write(prefs, true)
        delay = 11_000 // more than the timeout of the client
        Telemetry.used(date("2026-12-30 09"))
        assertEquals("/new", next(20)!!.getString("url"))
        Thread.sleep(10_500)
        Telemetry.used(date("2026-12-30 10"))
        assertNull(next(3))
    }

    @Test
    fun `off while a message is under way leaves no day behind`() {
        usageStart()
        delay = 1_000
        Telemetry.choose(prefs, usage = true, crashes = false)
        next(20)!!
        Telemetry.choose(prefs, usage = false, crashes = false)
        Thread.sleep(1_500)
        assertEquals("", prefs[Prefs.USAGE_DAY])
    }

    @Test
    fun `a day without a good answer of the server stays open`() {
        usageStart()
        Prefs.USAGE_STATS.write(prefs, true)
        status = 500
        delay = 300
        Telemetry.used(date("2026-12-30 09"))
        assertEquals("/new", next(20)!!.getString("url"))
        status = 200
        var again: JSONObject? = null
        repeat(20) { if (again == null) { Telemetry.used(date("2026-12-30 10")); again = next() } }
        assertEquals("/new", again!!.getString("url"))
    }

    @Test
    fun `a yes to the text of version 1_1_0 is asked again, a no stays a no`() {
        Prefs.USAGE_STATS.write(prefs, true)
        Prefs.CRASH_REPORTS.write(prefs, true)
        Prefs.TELEMETRY_CHOICE.write(prefs, "text 1, 1798045357606")
        usageStart()
        assertTrue(Telemetry.mustAsk(prefs[Prefs.TELEMETRY_CHOICE]) && "1798045357606" in prefs[Prefs.TELEMETRY_CHOICE])
        assertEquals(false to true, prefs[Prefs.USAGE_STATS] to prefs[Prefs.CRASH_REPORTS])
        Prefs.TELEMETRY_CHOICE.write(prefs, "text 1, 1798045357606")
        usageStart()
        assertEquals("text 1, 1798045357606", prefs[Prefs.TELEMETRY_CHOICE])
        assertFalse(Telemetry.mustAsk(prefs[Prefs.TELEMETRY_CHOICE]))
    }

    @Test
    fun `off works in the running app, also after the garbage collector ran`() {
        Telemetry.choose(prefs, usage = false, crashes = true)
        Telemetry.start(app)
        repeat(5) { Thread.sleep(100); System.gc() }
        val waiting = File(app.cacheDir, "sentry").apply { mkdirs() }
        Telemetry.choose(prefs, usage = false, crashes = false)
        repeat(50) { if (waiting.exists()) Thread.sleep(100) }
        assertFalse(waiting.exists())
    }

    @Test
    fun `nothing starts on its own`() {
        assertFalse(Sentry.isEnabled())
        assertTrue(app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PROVIDERS)
            .providers.orEmpty().none { "sentry" in it.name.lowercase() })
    }
}
