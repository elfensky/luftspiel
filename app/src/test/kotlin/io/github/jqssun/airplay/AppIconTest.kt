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
        .map { it.activityInfo.name.substringAfterLast(".Icon") to it.activityInfo.bannerResource }

    @Test
    @Config(application = AirPlayApp::class)
    fun `the icon changes when the user leaves the app, but not during a session`() {
        app.getSharedPreferences(Prefs.NAME, 0).edit().putString(Prefs.APP_ICON.key, Prefs.SUN).putBoolean(Prefs.APP_ICON_MINIMAL.key, true).commit()
        val screen = Robolectric.buildActivity(MainActivity::class.java).setup()
        val connections = ViewModelProvider(screen.get())[MainViewModel::class.java].let { model ->
            @Suppress("UNCHECKED_CAST")
            MainViewModel::class.java.getDeclaredField("_connectionCount").apply { isAccessible = true }.get(model) as MutableStateFlow<Int>
        }
        connections.value = 1
        screen.pause().stop()
        assertEquals("Play", entries(Intent.CATEGORY_LAUNCHER).single().first)
        screen.restart().resume()
        connections.value = 0
        assertEquals("Play", entries(Intent.CATEGORY_LAUNCHER).single().first)
        screen.pause().stop()
        assertEquals("SunMinimal", entries(Intent.CATEGORY_LAUNCHER).single().first)
    }

    @Test
    fun `each choice leaves exactly one entry for phones and for TVs`() {
        assertEquals(listOf("Play" to R.drawable.banner), entries(Intent.CATEGORY_LEANBACK_LAUNCHER))
        val banners = mapOf(
            Prefs.SUN to listOf("Sun" to R.drawable.banner_sun, "SunMinimal" to R.drawable.banner_sun_minimal),
            Prefs.LIGHT to listOf("Light" to R.drawable.banner_light, "LightMinimal" to R.drawable.banner_light_minimal),
            Prefs.DARK to listOf("Dark" to R.drawable.banner_dark, "DarkMinimal" to R.drawable.banner_dark_minimal),
            Prefs.PLAY to listOf("Play" to R.drawable.banner, "PlayMinimal" to R.drawable.banner_minimal)
        )
        assertEquals(Prefs.APP_ICONS.toSet(), banners.keys)
        banners.forEach { (icon, entries) ->
            entries.forEachIndexed { i, entry ->
                app.applyAppIcon(icon, minimal = i == 1)
                assertEquals(listOf(entry), entries(Intent.CATEGORY_LAUNCHER))
                assertEquals(listOf(entry), entries(Intent.CATEGORY_LEANBACK_LAUNCHER))
            }
        }
    }

    @Test
    fun `each entry has its own label that looks the same, or the TV home screen keeps the old tile`() {
        val labels = Prefs.APP_ICONS.flatMap { icon ->
            listOf(false, true).map { minimal ->
                app.applyAppIcon(icon, minimal)
                app.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER).setPackage(app.packageName), 0)
                    .single().loadLabel(app.packageManager).toString()
            }
        }
        assertEquals(labels, labels.distinct())
        // a debug build adds "(dev)" to the first one
        assertEquals(setOf("Luftspiel"), labels.map { it.replace("\u200B", "").removeSuffix(" (dev)") }.toSet())
    }
}
