package io.github.jqssun.airplay

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Looper
import android.view.WindowManager
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.SenderQuestion
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import io.github.jqssun.airplay.viewmodel.MainViewModel
import java.lang.reflect.Proxy
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Keeps what the app tells the system about picture-in-picture: Robolectric does not. */
class SystemPip : ExternalResource() {
    var params: PictureInPictureParams? = null
        private set
    private val client = Class.forName("android.app.ActivityClient")
    private val type = Class.forName("android.app.IActivityClientController")

    private fun use(controller: Any?) =
        ReflectionHelpers.callStaticMethod<Any?>(client, "setActivityClientController", ClassParameter(type, controller))

    override fun before() {
        val system = ReflectionHelpers.callStaticMethod<Any>(client, "getActivityClientController")
        use(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            if (method.name == "setPictureInPictureParams") params = args[1] as PictureInPictureParams
            method.invoke(system, *(args ?: emptyArray()))
        })
    }

    override fun after() { use(null) }
}

/** The rules of Google Play for an app on a TV and for a player in the background. No service runs here: the test sets its states. */
@RunWith(RobolectricTestRunner::class)
@Config(application = AirPlayApp::class)
class PlayRulesTest {

    private val app = ApplicationProvider.getApplicationContext<AirPlayApp>()

    @get:Rule
    val systemPip = SystemPip()

    private fun open(tv: Boolean = false) = shadowOf(app.packageManager).run {
        setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        setSystemFeature(PackageManager.FEATURE_LEANBACK, tv)
        Robolectric.buildActivity(MainActivity::class.java).setup().also { it.get().set("serverState", ServerState.RUNNING) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> MainActivity.set(name: String, value: T) {
        val field = MainViewModel::class.java.getDeclaredField("_$name").apply { isAccessible = true }
        (field.get(ViewModelProvider(this)[MainViewModel::class.java]) as MutableStateFlow<T>).value = value
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
    }

    /** Home, as far as the app decides it: from Android 12 the system reads this. */
    private fun MainActivity.homeStartsPip() = systemPip.params?.isAutoEnterEnabled ?: false

    @Test
    fun `Home on a phone keeps a picture in a small window, but not music`() {
        val screen = open().get()
        assertFalse(screen.homeStartsPip())
        screen.set("connectionCount", 1); screen.set("audioOnly", true)
        assertFalse("music", screen.homeStartsPip())
        screen.set("audioOnly", false); screen.set("mirroringActive", true)
        assertTrue("mirroring", screen.homeStartsPip())
        screen.set("mirroringActive", false)
        assertFalse(screen.homeStartsPip())
        screen.set("videoPlaybackActive", true)
        assertTrue("film", screen.homeStartsPip())
    }

    @Test
    fun `a TV has no small window at all`() {
        val screen = open(tv = true).get()
        screen.set("connectionCount", 1); screen.set("videoPlaybackActive", true)
        assertFalse(screen.homeStartsPip())
        screen.enterPip()
        assertFalse(screen.isInPictureInPictureMode)
    }

    private fun MainActivity.keepsScreenOn() =
        window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    @Test
    fun `the screen stays on for a PIN or a question after the sender closed its connection`() {
        val screen = open().get()
        assertFalse(screen.keepsScreenOn())
        screen.set("pinCode", "1234")
        assertTrue(screen.keepsScreenOn())
        screen.set("pinCode", null)
        assertFalse(screen.keepsScreenOn())
        screen.set("question", SenderQuestion(1, "iPhone", "10.0.0.2"))
        assertTrue(screen.keepsScreenOn())
    }

    @Test
    fun `a film stops when the user leaves the app on a TV, and goes on in the small window of a phone`() {
        for (tv in listOf(true, false)) {
            val screen = open(tv)
            screen.get().set("connectionCount", 1); screen.get().set("videoPlaybackActive", true)
            val playing = ViewModelProvider(screen.get())[MainViewModel::class.java].videoPlaying
            screen.pause()
            assertTrue(playing.value)
            screen.stop()
            assertEquals(!tv, playing.value)
        }
    }

    @Test
    fun `the service declares only the type that it uses`() {
        // each declared type needs a form and a video in the Play Console
        val service = app.packageManager.getServiceInfo(ComponentName(app, AirPlayService::class.java), 0)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, service.foregroundServiceType)
        val permissions = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!
        assertEquals(
            listOf("android.permission.FOREGROUND_SERVICE", "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE"),
            permissions.filter { it.startsWith("android.permission.FOREGROUND_SERVICE") }.sorted()
        )
    }
}
