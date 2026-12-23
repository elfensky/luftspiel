package io.github.jqssun.airplay

import android.app.Application
import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppIconTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun entries(category: String) = app.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(app.packageName), 0)
        .map { it.activityInfo.name.substringAfterLast(".Icon").lowercase() to it.activityInfo.bannerResource }

    @Test
    @Config(application = AirPlayApp::class)
    fun `the icon changes when the user leaves the app, but not during a session`() {
        app.getSharedPreferences(Prefs.NAME, 0).edit().putString(Prefs.APP_ICON.key, Prefs.SUN).commit()
        val screen = Robolectric.buildActivity(MainActivity::class.java).setup()
        val connections = ViewModelProvider(screen.get())[MainViewModel::class.java].let { model ->
            @Suppress("UNCHECKED_CAST")
            MainViewModel::class.java.getDeclaredField("_connectionCount").apply { isAccessible = true }.get(model) as MutableStateFlow<Int>
        }
        connections.value = 1
        screen.pause().stop()
        assertEquals(Prefs.PLAY, entries(Intent.CATEGORY_LAUNCHER).single().first)
        screen.restart().resume()
        connections.value = 0
        assertEquals(Prefs.PLAY, entries(Intent.CATEGORY_LAUNCHER).single().first)
        screen.pause().stop()
        assertEquals(Prefs.SUN, entries(Intent.CATEGORY_LAUNCHER).single().first)
    }

    @Test
    fun `each icon leaves exactly one entry for phones and for TVs`() {
        assertEquals(listOf("play" to R.drawable.banner), entries(Intent.CATEGORY_LEANBACK_LAUNCHER))
        val banners = mapOf(
            Prefs.SUN to R.drawable.banner_sun, Prefs.MINIMAL to R.drawable.banner_minimal,
            Prefs.LIGHT to R.drawable.banner_light, Prefs.DARK to R.drawable.banner_dark, Prefs.PLAY to R.drawable.banner
        )
        assertEquals(Prefs.APP_ICONS.toSet(), banners.keys)
        banners.forEach { (icon, banner) ->
            app.applyAppIcon(icon)
            assertEquals(listOf(icon to banner), entries(Intent.CATEGORY_LAUNCHER))
            assertEquals(listOf(icon to banner), entries(Intent.CATEGORY_LEANBACK_LAUNCHER))
        }
    }
}
