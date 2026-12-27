package io.github.jqssun.airplay

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import io.github.jqssun.airplay.viewmodel.MainViewModel
import io.github.jqssun.airplay.viewmodel.UpdateCheck
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class UpdatesTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = app.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
    private val viewModel by lazy { MainViewModel(app) }
    // the headers of each request
    private val requests: MutableList<Map<String, List<String>>> = Collections.synchronizedList(mutableListOf())
    @Volatile private var status = 200
    @Volatile private var answer = ""
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { call ->
            requests += call.requestHeaders.toMap()
            if (status in 300..399) call.responseHeaders.add("Location", "/other")
            // the app can close the connection before it has read all
            runCatching { call.sendResponseHeaders(status, 0); call.responseBody.use { it.write(answer.toByteArray()) } }
            call.close()
        }
        start()
    }

    @Before
    fun local() { Updates.api = "http://127.0.0.1:${server.address.port}/" }

    @After
    fun stop() { server.stop(0) }

    private fun tag(name: String) = """{"html_url": "https://example.org/other", "tag_name": "$name", "assets": []}"""
    private fun date(text: String) = SimpleDateFormat("yyyy-MM-dd HH", Locale.US).parse(text)!!.time

    private fun finish(): UpdateCheck {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (viewModel.updateCheck.value != UpdateCheck.RUNNING) return viewModel.updateCheck.value
            Thread.sleep(50)
        }
        return viewModel.updateCheck.value
    }

    private fun press(text: String): UpdateCheck {
        answer = text
        viewModel.checkForUpdate()
        return finish()
    }

    @Test
    fun `only a higher number is a new version`() {
        fun newer(version: String, installed: String) = Updates.isNewer(version, installed)
        assertTrue(newer("1.4.1", "1.4.0"))
        assertTrue(newer("1.10.0", "1.9.9"))
        assertTrue(newer("2.0", "1.4.0"))
        assertFalse(newer("1.4.0", "1.4.0"))
        assertFalse(newer("1.4", "1.4.0"))
        assertFalse(newer("1.3.9", "1.4.0"))
        assertFalse(newer("", "1.4.0"))
    }

    @Test
    fun `the button finds a newer version`() {
        assertEquals(UpdateCheck.DONE, press(tag("v99.0.1")))
        assertEquals("99.0.1", prefs[Prefs.UPDATE_VERSION])
        assertTrue(Updates.isNewer(prefs[Prefs.UPDATE_VERSION]))
    }

    @Test
    fun `the same and an older version are not new`() {
        for (version in listOf(BuildConfig.VERSION_NAME, "0.9.0")) {
            assertEquals(UpdateCheck.DONE, press(tag("v$version")))
            assertEquals(version, prefs[Prefs.UPDATE_VERSION])
            assertFalse(Updates.isNewer(prefs[Prefs.UPDATE_VERSION]))
        }
    }

    @Test
    fun `an answer that is not valid changes nothing`() {
        press(tag("v99.0.1"))
        val bad = listOf(
            "", "<html>", "[]", "{}", """{"tag_name": 99.2}""", """{"tag_name": null}""",
            tag(""), tag("v"), tag("latest"), tag("99.2-beta"), tag("99..2"), tag("99.2."), tag("vv99.2"), tag("99.2\\n"),
            tag("https://example.org/99.2"), tag("\u0669\u0669.2"), tag("99999999999.2"), tag("1.2.3.4.5"),
            "[".repeat(200_000),
            // valid, but too large
            tag("99.2").dropLast(1) + ", \"body\": \"" + "x".repeat(2_000_000) + "\"}",
        )
        for (text in bad) {
            assertEquals(text.take(60), UpdateCheck.FAILED, press(text))
            assertEquals(text.take(60), "99.0.1", prefs[Prefs.UPDATE_VERSION])
        }
    }

    @Test
    fun `an error or another address is no answer`() {
        for (code in listOf(302, 403, 404, 500)) {
            status = code
            requests.clear()
            assertEquals("$code", UpdateCheck.FAILED, press(tag("v99.0.1")))
            assertEquals("$code: the app must not follow", 1, requests.size)
        }
        assertEquals("", prefs[Prefs.UPDATE_VERSION])
    }

    @Test
    fun `no network is no answer`() {
        server.stop(0)
        assertEquals(UpdateCheck.FAILED, press(""))
        assertEquals("", prefs[Prefs.UPDATE_VERSION])
    }

    @Test
    fun `the request names the app and nothing else`() {
        press(tag("v99.0.1"))
        val headers = requests.single()
        assertEquals(listOf("Luftspiel"), headers["User-agent"])
        // these come from the HTTP client of Java, not from the app
        assertEquals(setOf("User-agent"), headers.keys - setOf("Host", "Connection", "Accept"))
    }

    private fun open(time: String): Int {
        val before = requests.size
        answer = tag("v99.0.1")
        viewModel.checkForUpdateDaily(date(time))
        finish()
        return requests.size - before
    }

    @Test
    fun `with the switch off, only the button asks`() {
        assertFalse(prefs[Prefs.UPDATE_NOTICE])
        assertEquals(0, open("2026-12-30 09"))
        assertEquals(0, open("2026-12-31 09"))
        assertEquals(UpdateCheck.DONE, press(tag("v99.0.1")))
        assertEquals(1, requests.size)
    }

    @Test
    fun `with the switch on, the app asks once per day, also without an answer`() {
        Prefs.UPDATE_NOTICE.write(prefs, true)
        assertEquals(1, open("2026-12-30 09"))
        assertEquals(0, open("2026-12-30 23"))
        status = 500
        assertEquals(1, open("2026-12-31 00"))
        assertEquals(0, open("2026-12-31 10"))
        // the clock of a TV box is behind until it finds the time
        assertEquals(0, open("2015-01-01 01"))
    }

    @Test
    fun `an app from F-Droid never asks`() {
        app.packageManager.setInstallerPackageName(app.packageName, "org.fdroid.fdroid")
        Prefs.UPDATE_NOTICE.write(prefs, true)
        assertEquals(0, open("2026-12-30 09"))
        press(tag("v99.0.1"))
        assertEquals(0, requests.size)
    }
}
