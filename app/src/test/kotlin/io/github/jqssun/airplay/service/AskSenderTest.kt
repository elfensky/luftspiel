package io.github.jqssun.airplay.service

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.opengl.EGL14
import android.opengl.EGLSurface
import androidx.test.core.app.ApplicationProvider
import io.github.jqssun.airplay.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(
    application = Application::class, shadows = [ShadowNativeBridge::class],
    instrumentedPackages = ["io.github.jqssun.airplay.bridge"]
)
class AskSenderTest {

    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
    private val answers = ShadowNativeBridge.answers

    private val service by lazy {
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        Robolectric.buildService(AirPlayService::class.java).create().get().apply { startServer() }
    }

    @Before
    fun setUp() = answers.clear()

    private fun ask(id: Int, name: String = "Anna's iPhone") = service.onAskSender(id, name.toByteArray(), "10.0.0.2")

    private fun opened() = shadowOf(service).run {
        ShadowLooper.idleMainLooper()
        nextStartedActivity?.getLongExtra(AirPlayService.EXTRA_LAUNCHED_FOR_SESSION, 0L)
    }

    private fun focus() = shadowOf(service.getSystemService(AudioManager::class.java)).lastAudioFocusRequest

    @Test
    fun `the receiver asks only with the setting, and never with the PIN`() {
        for ((ask, pin, expected) in listOf(Triple(false, false, 0), Triple(true, false, 1), Triple(true, true, 0))) {
            Prefs.ASK_SENDER.write(prefs, ask)
            Prefs.REQUIRE_PIN.write(prefs, pin)
            service.stopServer()
            service.startServer()
            assertEquals("ask=$ask pin=$pin", expected, ShadowNativeBridge.ask)
        }
        assertEquals(false, Prefs.ASK_SENDER.def)
        assertTrue("a change starts the receiver again", Prefs.ASK_SENDER.restart)
    }

    @Test
    fun `a question opens the app, and other players pause only after Allow`() {
        service.onConnectionInit()
        ask(1)
        assertEquals(1L, opened())
        assertEquals(SenderQuestion(1, "Anna's iPhone", "10.0.0.2"), service.question.value)
        val text = shadowOf(service.getSystemService(NotificationManager::class.java)).allNotifications.last().extras
        assertEquals("Allow this device?" to "Anna's iPhone", text.getString(Notification.EXTRA_TITLE) to text.getString(Notification.EXTRA_TEXT))
        assertNull(focus())
        service.answerSender(1, true)
        assertEquals(listOf(1 to true), answers)
        assertNull(service.question.value)
        assertNotNull(focus())
        // the sender starts: the same session
        service.onAudioFormat(2, 352, false)
        assertNull(opened())
        ShadowLooper.idleMainLooper(60, TimeUnit.SECONDS)
        assertEquals(listOf(1 to true), answers)
    }

    @Test
    fun `no answer in 30 seconds means Refuse, and the app closes when the sender leaves`() {
        service.onConnectionInit()
        ask(1)
        ShadowLooper.idleMainLooper(29, TimeUnit.SECONDS)
        assertEquals(emptyList<Any>(), answers)
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        assertEquals(listOf(1 to false), answers)
        assertNull(service.question.value)
        assertNull(focus())
        // too late
        service.answerSender(1, true)
        assertEquals(1, answers.size)
        assertEquals(0L, service.endedSession.value)
        service.onConnectionDestroy()
        assertEquals(1L, service.endedSession.value)
    }

    @Test
    fun `the question stays when the sender leaves first`() {
        service.onConnectionInit()
        ask(1)
        service.onConnectionDestroy()
        assertNotNull(service.question.value)
        assertEquals(0L, service.endedSession.value)
        service.answerSender(1, true)
        assertEquals(listOf(1 to true), answers)
        assertEquals(1L, service.endedSession.value)
    }

    @Test
    fun `a question during a session brings the app to the front and does not end the session`() {
        service.onConnectionInit()
        service.onAudioFormat(2, 352, false)
        assertEquals(1L, opened())
        service.onConnectionInit()
        ask(1)
        assertEquals(1L, opened())
        service.answerSender(1, false)
        service.onConnectionDestroy()
        assertEquals(0L, service.endedSession.value)
        assertTrue(service.audioOnly.value)
    }

    @Test
    fun `a receiver that stops takes the question away`() {
        service.onConnectionInit()
        ask(1)
        service.stopServer()
        assertNull(service.question.value)
        ShadowLooper.idleMainLooper(60, TimeUnit.SECONDS)
        assertEquals(emptyList<Any>(), answers)
    }

    @Test
    fun `the name of a sender is one short line without tricks`() {
        fun name(text: String) = senderName(text.toByteArray())
        assertEquals("Anna's iPhone", name("Anna's iPhone"))
        assertEquals("Телефон Анны 📱", name("Телефон Анны 📱"))
        assertEquals("هاتف", name("هاتف"))
        assertEquals("one two three", name("  one\n\n\n\ttwo\u2028three\u0000 "))
        // direction marks, zero width characters and a mark of the byte order
        assertEquals("gpj.exe", name("\u202E\u2066gpj\u200B\u200F.\uFEFFexe\u2069"))
        assertEquals("a\u0301\u0302b", name("a" + "\u0301\u0302".repeat(50) + "b"))
        assertEquals("", name("\n\u202E \u200B"))
        assertEquals("", senderName(ByteArray(0)))
        assertEquals("x".repeat(40), name("x".repeat(40)))
        assertEquals("x".repeat(39) + "…", name("x".repeat(41)))
        // whole characters, also when the bytes end in the middle of one
        assertEquals("📱".repeat(39) + "…", name("📱".repeat(64)))
        assertEquals("A\uFFFD", senderName("A📱".toByteArray().copyOf(3)))
    }
}
