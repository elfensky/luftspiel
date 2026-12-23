package io.github.jqssun.airplay

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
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
