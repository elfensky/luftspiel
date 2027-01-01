package io.github.jqssun.airplay.ui

import android.app.Application
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.AudioManager
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jqssun.airplay.BuildConfig
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.Updates
import io.github.jqssun.airplay.audio.DacpPlayer
import io.github.jqssun.airplay.audio.TrackInfo
import io.github.jqssun.airplay.service.AirPlayService
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import io.github.jqssun.airplay.ui.theme.AirPlayTheme
import io.github.jqssun.airplay.viewmodel.MainViewModel
import io.github.jqssun.airplay.viewmodel.UpdateCheck
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File

private const val TV = "w960dp-h540dp-land-television-xhdpi"
private const val PHONE = "w411dp-h891dp-port-xhdpi"
private const val SMALL_PHONE = "w360dp-h640dp-port-xhdpi"
// long enough for all settings
private const val LONG_PHONE = "w411dp-h7000dp-port-mdpi"
private const val PHONE_LANDSCAPE = "w891dp-h411dp-land-xhdpi"
private const val SMALL_LANDSCAPE = "w640dp-h360dp-land-xhdpi"
private const val TABLET = "w1024dp-h768dp-land-xhdpi"
private const val FOLDABLE = "w841dp-h700dp-land-xhdpi"
private const val SPLIT_SCREEN = "w411dp-h430dp-port-xhdpi"

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = TV)
class AppScreensTest {

    private val rule = createAndroidComposeRule<ComponentActivity>()

    // the activity of the rule is not in the app's manifest
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : TestWatcher() {
        override fun starting(description: Description) {
            // as with a remote: in touch mode, buttons never have the focus
            InstrumentationRegistry.getInstrumentation().setInTouchMode("touch" in description.methodName)
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            ShadowSettings.setCanDrawOverlays(true)
        }
    }).around(rule)

    private val viewModel by lazy {
        MainViewModel(ApplicationProvider.getApplicationContext()).apply {
            set(Prefs.SERVER_NAME, "Living room")
            chooseTelemetry(usage = false, crashes = false)
        }
    }

    // the service fills these states; no service runs here
    @Suppress("UNCHECKED_CAST")
    private fun <T> state(name: String, value: T) {
        val field = MainViewModel::class.java.getDeclaredField("_$name").apply { isAccessible = true }
        (field.get(viewModel) as MutableStateFlow<T>).value = value
    }

    private fun start(dark: Boolean = true, black: Boolean = false) {
        state("serverState", ServerState.RUNNING)
        rule.setContent { AirPlayTheme(dark, black, viewModel.pref(Prefs.ACCENT).collectAsState().value) { MainScreen(viewModel, onSurfaceAvailable = {}, onSurfaceDestroyed = {}) } }
        rule.waitForIdle()
    }

    private fun startMusic(tv: Boolean = false, sync: Boolean = true, connected: Boolean = true) {
        viewModel.set(Prefs.SYNC_CLIENT_VOLUME, sync)
        val track = TrackInfo("Here Comes the Sun", "The Beatles", "Abbey Road", coverArt = cover())
        state("serverState", ServerState.RUNNING); state("connectionCount", 1); state("trackInfo", track)
        state("clientVolumeAdjustable", connected); state("clientVolume", 0.75f)
        rule.activity.getSystemService(AudioManager::class.java).run {
            setStreamVolume(AudioManager.STREAM_MUSIC, getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 6 / 10, 0)
        }
        val player = DacpPlayer(
            Looper.getMainLooper(), { null },
            { DacpPlayer.Snapshot(track, null, durationMs = 185_000, playing = true, active = true) }, { 89_000 }, {}
        )
        rule.mainClock.autoAdvance = false
        rule.setContent { AirPlayTheme(true) { HomeScreen(viewModel, player, {}, {}, {}, {}, if (tv) ({}) else null, {}, showAudioMode = true) } }
        rule.mainClock.advanceTimeBy(2_000)
    }

    private fun cover() = System.getenv("COVER")?.let { android.graphics.BitmapFactory.decodeFile(it) }
        ?: Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(226, 86, 47)) }

    private fun remote() {
        shadowOf(rule.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
    }

    // one letter per key: l, r, u, d, and o for OK
    private fun keys(text: String) = text.forEach { c ->
        val k = when (c) { 'l' -> Key.DirectionLeft; 'r' -> Key.DirectionRight; 'u' -> Key.DirectionUp; 'd' -> Key.DirectionDown; else -> Key.Enter }
        rule.onRoot().performKeyInput { pressKey(k) }
        rule.waitForIdle()
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    // the picture is in build/app-screens for a look by eye
    private fun picture(name: String, view: View = rule.activity.window.decorView) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/app-screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `a TV reaches every settings group and comes back with the remote`() {
        remote()
        start()
        rule.onNodeWithText("Living room").assertIsDisplayed()
        rule.onNodeWithText("Stop").assertIsFocused()
        picture("tv-home")
        keys("ro")
        rule.onNodeWithText("General").assertIsFocused()
        picture("tv-settings-general")
        keys("dd")
        rule.onNodeWithText("Display").assertIsFocused()
        rule.onNodeWithText("Album cover side").assertIsDisplayed()
        // right into the settings, down past other rows, left: the open group gets the focus, not the nearest one
        keys("rdd")
        picture("tv-settings-display")
        repeat(4) { keys("l") }
        rule.onNodeWithText("Display").assertIsFocused()
        rule.onNodeWithText("Album cover side").assertIsDisplayed()
        keys("r")
        back()
        rule.onNodeWithText("Display").assertIsFocused()
        back()
        rule.onNodeWithText("Stop").assertIsFocused()
    }

    @Test
    fun `a TV shows both codes for a bug report`() {
        remote()
        start()
        keys("rodddddd")
        rule.onNodeWithText("Report a problem").assertIsFocused()
        rule.onNodeWithContentDescription("QR code for the issues page on GitHub").assertIsDisplayed()
        rule.onNodeWithContentDescription("QR code for an email to support").assertIsDisplayed()
        picture("tv-report")
        keys("rolo")
        rule.onNodeWithContentDescription("QR code for the issues page on GitHub").performTouchInput { click() }
        assertNull("a TV must not open a browser", shadowOf(rule.activity).nextStartedActivity)
    }

    @Test
    fun `a TV shows a code for the privacy policy`() {
        remote()
        start()
        keys("roddddd")
        rule.onNodeWithText("Privacy").assertIsFocused()
        keys("rddo")
        rule.onNodeWithContentDescription("QR code for the privacy policy").assertIsDisplayed()
        rule.onNodeWithText("drunik.be/privacy/luftspiel", substring = true).assertIsDisplayed()
        picture("tv-privacy")
        rule.onNodeWithText("Privacy policy").performTouchInput { click() }
        assertNull("a TV must not open a browser", shadowOf(rule.activity).nextStartedActivity)
    }

    // Google allows no small window with a film or music on a TV, so there is no button for it
    private fun pipButtons(expected: Int) {
        shadowOf(rule.activity.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        viewModel.set(Prefs.AUTO_FULLSCREEN, false)
        state("mirroringActive", true); state("connectionCount", 1)
        start()
        rule.onAllNodesWithText("Picture-in-Picture").assertCountEquals(expected)
        rule.onNodeWithText("Fullscreen").performClick()
        rule.onAllNodesWithContentDescription("Picture-in-Picture").assertCountEquals(expected)
        rule.onNodeWithContentDescription("Exit fullscreen").assertExists()
        state("mirroringActive", false); state("videoPlaybackActive", true)
        rule.mainClock.autoAdvance = false
        // the first frames only build the screen of the film
        rule.mainClock.advanceTimeBy(1_000)
        viewModel.showVideoOverlay()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithContentDescription("Lock controls").assertExists()
        rule.onAllNodesWithContentDescription("Picture-in-Picture").assertCountEquals(expected)
    }

    @Test
    fun `a TV has no button for picture-in-picture`() { remote(); pipButtons(0) }

    @Test
    @Config(qualifiers = PHONE)
    fun `a phone has a button for picture-in-picture`() = pipButtons(1)

    @Test
    fun `a TV asks once and sends nothing without a yes`() {
        remote()
        viewModel.set(Prefs.TELEMETRY_CHOICE, "")
        start()
        rule.onNodeWithText("Help to improve Luftspiel?").assertIsDisplayed()
        rule.onNodeWithText("Save my choice").assertIsDisplayed()
        rule.onNodeWithContentDescription("QR code for the privacy policy").assertIsDisplayed()
        rule.onNodeWithText("drunik.be/privacy/luftspiel", substring = true).assertIsDisplayed()
        // a remote moves between the boxes only, so text that must scroll stays out of reach
        assertEquals(0f, rule.onNode(hasScrollAction() and hasAnyAncestor(isDialog())).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue())
        picture("tv-telemetry", ShadowDialog.getLatestDialog().window!!.decorView)
        rule.onNodeWithText("No thanks").performClick()
        rule.onNodeWithText("Help to improve Luftspiel?").assertDoesNotExist()
        assertEquals(false to false, viewModel.pref(Prefs.USAGE_STATS).value to viewModel.pref(Prefs.CRASH_REPORTS).value)
    }

    @Test
    @Config(qualifiers = SMALL_PHONE)
    fun `each choice counts for itself, and the settings can take it back`() {
        viewModel.set(Prefs.TELEMETRY_CHOICE, "")
        start()
        rule.onNodeWithText("Send crash reports").performScrollTo().performClick()
        rule.onNodeWithText("Privacy policy:", substring = true).performScrollTo().performClick()
        assertEquals("https://drunik.be/privacy/luftspiel#luftspiel", shadowOf(rule.activity).nextStartedActivity.dataString)
        // another device looks at the receiver for a moment
        state("connectionCount", 1); rule.waitForIdle()
        state("connectionCount", 0); rule.waitForIdle()
        picture("small-phone-telemetry", ShadowDialog.getLatestDialog().window!!.decorView)
        rule.onNodeWithText("Save my choice").performClick()
        rule.waitForIdle()
        assertEquals(false to true, viewModel.pref(Prefs.USAGE_STATS).value to viewModel.pref(Prefs.CRASH_REPORTS).value)
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Send crash reports").performScrollTo().performClick()
        rule.waitForIdle()
        picture("small-phone-privacy")
        assertEquals(false, viewModel.pref(Prefs.CRASH_REPORTS).value)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a phone opens the GitHub page and a mail`() {
        start()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("GitHub").performScrollTo().performClick()
        assertEquals("https://github.com/elfensky/luftspiel/issues", shadowOf(rule.activity).nextStartedActivity.dataString)
        picture("phone-report")
        rule.onNodeWithText("Email").performClick()
        assertEquals("mailto:support@drunik.be", shadowOf(rule.activity).nextStartedActivity.dataString)
        rule.onNodeWithText("Privacy policy").performScrollTo().performClick()
        assertEquals("https://drunik.be/privacy/luftspiel#luftspiel", shadowOf(rule.activity).nextStartedActivity.dataString)
    }

    @Test
    fun `the donation code is on the screen of a TV`() {
        remote()
        start()
        keys("roddddddd")
        rule.onNodeWithText("Donate").assertIsFocused()
        rule.onNodeWithContentDescription("QR code for the Ko-fi page").assertIsDisplayed()
        rule.onNodeWithText("ko-fi.com/elfensky").assertIsDisplayed()
        picture("tv-donate")
        keys("ro")
        assertNull("a TV must not open a browser", shadowOf(rule.activity).nextStartedActivity)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a phone opens the donation page`() {
        start()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Buy me a coffee").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("QR code for the Ko-fi page").assertDoesNotExist()
        picture("phone-donate")
        rule.onNodeWithText("Buy me a coffee").performClick()
        assertEquals("https://ko-fi.com/elfensky", shadowOf(rule.activity).nextStartedActivity.dataString)
    }

    @Test
    fun `the remote changes a setting`() {
        remote()
        start()
        // right lands on the first setting, down on the last picture of the next one
        keys("roddrdlo")
        assertEquals(Prefs.RIGHT, viewModel.pref(Prefs.COVER_SIDE).value)
        picture("tv-cover-side")
    }

    private fun pairedSenders(vararg keys: String) =
        rule.activity.filesDir.resolve("airplay.pem.clients").writeText(keys.joinToString("") { "$it\n" })

    @Test
    fun `the remote forgets the paired senders and stays on the button`() {
        remote()
        // Robolectric has no EGL, and the renderer reads this constant
        EGL14.EGL_NO_SURFACE = ReflectionHelpers.callConstructor(EGLSurface::class.java, ClassParameter.from(Long::class.java, 0L))
        viewModel.set(Prefs.REQUIRE_PIN, true)
        pairedSenders("key-1=", "key-2=")
        viewModel.bindService(Robolectric.buildService(AirPlayService::class.java).create().get())
        // the clock of the test starts at 0, so the service takes "never" for "just now"
        state("videoSessionPending", false)
        start()
        keys("rodrddd")
        rule.onNodeWithText("Forget paired senders (2)").assertIsFocused()
        picture("tv-forget-senders")
        keys("o")
        rule.onNodeWithText("Forget paired senders (0)").assertIsFocused()
        keys("uo")
        assertEquals(true, viewModel.pref(Prefs.PIN_EACH_TIME).value)
        picture("tv-pin-each-time")
    }

    private fun pinSettings(name: String, dark: Boolean = true, black: Boolean = false) {
        viewModel.set(Prefs.REQUIRE_PIN, true)
        pairedSenders("key-1=")
        start(dark, black)
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Forget paired senders (1)").performScrollTo().assertIsDisplayed()
        // another sender pairs while the settings are open, and its picture closes the PIN
        viewModel.showPin("1234")
        rule.waitForIdle()
        pairedSenders("key-1=", "key-2=")
        viewModel.showPin(null)
        rule.onNodeWithText("Forget paired senders (2)").assertIsDisplayed()
        picture(name)
    }

    @Test @Config(qualifiers = PHONE) fun `PIN settings on a phone`() = pinSettings("phone-pin-settings")
    @Test @Config(qualifiers = PHONE) fun `PIN settings on a phone in the light theme`() = pinSettings("phone-pin-settings-light", dark = false)
    @Test @Config(qualifiers = PHONE) fun `PIN settings on a phone in the black theme`() = pinSettings("phone-pin-settings-black", black = true)

    @Test
    @Config(qualifiers = LONG_PHONE)
    fun `without the PIN there is nothing to forget`() {
        start()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Require PIN (Beta)").assertIsDisplayed()
        rule.onAllNodesWithText("Forget paired senders", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("Ask for the PIN each time").assertCountEquals(0)
    }

    @Test
    fun `a TV offers its tiles as app icons`() {
        remote()
        start()
        keys("rodd")
        rule.onNodeWithText("Sun").performScrollTo().performClick()
        rule.onNodeWithText("Minimal app icon").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(Prefs.SUN to true, viewModel.pref(Prefs.APP_ICON).value to viewModel.pref(Prefs.APP_ICON_MINIMAL).value)
        picture("tv-app-icon")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a phone offers its icons, without the name of the TV tile`() {
        start()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Sun").performScrollTo().performClick()
        assertEquals(Prefs.SUN, viewModel.pref(Prefs.APP_ICON).value)
        rule.onNodeWithText("Minimal app icon").assertDoesNotExist()
        picture("phone-app-icon")
    }

    @Test
    fun `a TV shows music in the normal screen`() {
        remote()
        startMusic(tv = true)
        rule.onNodeWithContentDescription("Play/Pause").assertIsDisplayed()
        volumeSliders()
        picture("tv-music")
    }

    @Test
    fun `a TV with separate volumes shows the sender volume only`() {
        remote()
        startMusic(tv = true, sync = false)
        volumeSliders("Sender volume")
        picture("tv-music-sync-off")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `phone screens`() {
        start()
        picture("phone-home")
        rule.onNodeWithText("Settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("General").assertIsDisplayed()
        picture("phone-settings")
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Living room").assertIsDisplayed()
        rule.onNodeWithText("Logs").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `the logs open from the settings and lead back to the same place`() {
        start()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Logs").performScrollTo().performClick()
        rule.onNodeWithText("Export").assertIsDisplayed()
        picture("phone-logs")
        back()
        rule.onNodeWithText("Logs").assertIsDisplayed()
        back()
        rule.onNodeWithText("Living room").assertIsDisplayed()
    }

    @Test
    fun `the remote opens the logs and comes back to the same group`() {
        remote()
        start()
        keys("rodddd")
        rule.onNodeWithText("Developer").assertIsFocused()
        // right lands on the nearest row, the logs are the first one
        keys("ruo")
        rule.onNodeWithText("Export").assertIsFocused()
        picture("tv-logs")
        back()
        rule.onNodeWithText("Developer").assertIsFocused()
    }

    @Test
    fun `the remote picks an accent`() {
        remote()
        start(black = true)
        keys("rodd")
        rule.onNodeWithContentDescription("Red").performScrollTo().requestFocus()
        keys("o")
        assertEquals("#E53935", viewModel.pref(Prefs.ACCENT).value)
        rule.onNodeWithContentDescription("Red").assertIsSelected()
        picture("tv-accent-black")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a colour code sets the accent once it is complete`() {
        start(dark = false)
        rule.onNodeWithText("Settings").performClick()
        rule.onAllNodesWithText("Custom")[2].performScrollTo().performClick()
        val field = rule.onNodeWithText("Color code (RRGGBB)").performScrollTo()
        field.performTextReplacement("12ab")
        assertEquals(Prefs.ACCENT.def, viewModel.pref(Prefs.ACCENT).value)
        field.performTextReplacement("#a01fz8b")
        rule.waitForIdle()
        assertEquals("#A01F8B", viewModel.pref(Prefs.ACCENT).value)
        picture("phone-accent-white")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `phone in the light theme`() {
        start(dark = false)
        picture("phone-home-light")
        rule.onNodeWithText("Settings").performClick()
        rule.waitForIdle()
        picture("phone-settings-light")
    }

    @Test
    @Config(qualifiers = LONG_PHONE)
    fun `the settings show what each position does`() {
        start()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("The picture fills the screen", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Separate").performClick()
        assertEquals(false, viewModel.pref(Prefs.BLEND_COVER).value)
        rule.onNodeWithText("Separate").assertIsSelected()
        picture("all-settings")
    }

    @Test
    @Config(qualifiers = LONG_PHONE)
    fun `the settings in the light theme`() {
        start(dark = false)
        rule.onNodeWithText("Settings").performClick()
        rule.waitForIdle()
        picture("all-settings-light")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `phone music`() {
        startMusic()
        volumeSliders("Volume")
        picture("phone-music")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `the volume slider sets the receiver without a sender connection`() {
        startMusic(connected = false)
        rule.onNodeWithContentDescription("Volume").assertIsEnabled().performSemanticsAction(SemanticsActions.SetProgress) { it(0.2f) }
        val audio = rule.activity.getSystemService(AudioManager::class.java)
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 2 / 10, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a phone with separate volumes shows the sender volume only`() {
        startMusic(sync = false)
        volumeSliders("Sender volume")
        rule.onNodeWithContentDescription("Sender volume").assertIsEnabled()
        picture("phone-music-sync-off")
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `the sender volume needs a sender connection`() {
        startMusic(sync = false, connected = false)
        volumeSliders("Sender volume")
        rule.onNodeWithContentDescription("Sender volume").assertIsNotEnabled()
    }

    // these sliders and no other one
    private fun volumeSliders(vararg labels: String) {
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).assertCountEquals(labels.size)
        labels.forEach { rule.onNodeWithContentDescription(it).assertIsDisplayed() }
    }

    // every control has its full size and is on the screen, or a scroll brings it there
    private fun musicControlsFit(name: String, scrolls: Boolean = true) {
        startMusic()
        picture(name)
        fun usable(node: SemanticsNodeInteraction, width: Dp) {
            // not performScrollTo: it waits without end while the clock stands still
            if (scrolls && !node.isDisplayed()) { rule.onRoot().performTouchInput { swipeUp() }; rule.mainClock.advanceTimeBy(2_000) }
            node.assertIsDisplayed().assertWidthIsAtLeast(width).assertHeightIsAtLeast(40.dp)
        }
        listOf("Stop", "Settings").forEach { usable(rule.onNodeWithText(it), 60.dp) }
        listOf("Rewind", "Previous track", "Play/Pause", "Next track", "Fast forward").forEach { usable(rule.onNodeWithContentDescription(it), 48.dp) }
        usable(rule.onNodeWithContentDescription("Volume"), 120.dp)
    }

    @Test
    @Config(qualifiers = SMALL_PHONE)
    fun `music controls fit on a small phone`() = musicControlsFit("small-phone-music", scrolls = false)

    @Test
    @Config(qualifiers = PHONE_LANDSCAPE)
    fun `music controls fit on a phone in landscape`() = musicControlsFit("landscape-music")

    @Test
    @Config(qualifiers = SMALL_LANDSCAPE)
    fun `music controls fit on a small phone in landscape`() = musicControlsFit("small-landscape-music")

    @Test
    @Config(qualifiers = TABLET)
    fun `music controls fit on a tablet`() = musicControlsFit("tablet-music")

    @Test
    @Config(qualifiers = FOLDABLE)
    fun `music controls fit on a foldable`() = musicControlsFit("foldable-music")

    @Test
    @Config(qualifiers = SPLIT_SCREEN)
    fun `music controls fit in split screen`() = musicControlsFit("split-music")

    @Test
    fun `Back leaves the settings of a TV with a touch screen`() {
        remote()
        start()
        rule.onNodeWithText("Settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("General").assertIsNotFocused()
        back()
        rule.onNodeWithText("Ready for AirPlay").assertIsDisplayed()
    }

    @Test
    fun `the remote keeps the focus when mirroring ends`() {
        remote()
        state("mirroringActive", true)
        start()
        rule.onNodeWithText("Fullscreen").requestFocus()
        rule.waitForIdle()
        state("mirroringActive", false)
        rule.waitForIdle()
        rule.onNodeWithText("Stop").assertIsFocused()
    }

    // a TV cannot turn: Fire OS then draws the whole app stretched
    private fun tallVideo() {
        state("videoPlaybackActive", true); state("videoPlaybackAspect", 9f / 16f)
        rule.mainClock.autoAdvance = false
        start()
        viewModel.showVideoOverlay()
        rule.mainClock.advanceTimeBy(1_000)
    }

    @Test
    fun `a TV does not turn for a tall video`() {
        remote()
        tallVideo()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, rule.activity.requestedOrientation)
        rule.onNodeWithContentDescription("Lock controls").assertExists()
        rule.onNodeWithContentDescription("Rotate screen").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a phone turns for a tall video`() {
        tallVideo()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, rule.activity.requestedOrientation)
        rule.onNodeWithContentDescription("Rotate screen").assertExists()
    }

    /** Plays a film with hidden controls. Returns if it plays after each of three keys: OK, OK, and a long press of OK. */
    private fun okDuringFilm(): List<Boolean> {
        state("videoPlaybackActive", true)
        rule.mainClock.autoAdvance = false
        start()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithContentDescription("Lock controls").assertDoesNotExist()
        return listOf(50L, 50L, 1_500L).map { ms ->
            // the test sends repeated key events after 0.5 s, as a remote does
            rule.onRoot().performKeyInput { keyDown(Key.DirectionCenter); advanceEventTime(ms); keyUp(Key.DirectionCenter) }
            rule.mainClock.advanceTimeBy(1_000)
            rule.onNodeWithContentDescription("Lock controls").assertExists()
            viewModel.videoPlaying.value
        }
    }

    // Google's rule TV-PC
    @Test
    fun `OK pauses a film on a TV at the first press, and the next OK continues`() {
        remote()
        assertEquals(listOf(false, true, false), okDuringFilm())
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `the first OK of a keyboard on a phone only shows the controls`() =
        assertEquals(listOf(true, false, true), okDuringFilm())

    // a dialog window made behind the TV home screen stays empty on Android 9, also when the app comes to the front
    @Test
    fun `a PIN that comes in the background opens its dialog only when the app is in front`() {
        start()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        state("pinCode", "1234")
        rule.waitForIdle()
        assertNull(ShadowDialog.getLatestDialog())
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.onNodeWithText("1234").assertIsDisplayed()
    }

    private fun showPin(pin: String) {
        state("pinCode", pin)
        rule.waitForIdle()
    }

    @Test
    fun `a TV shows a PIN that comes in the background only when the app is in front`() {
        remote()
        start()
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        showPin("1234")
        assertNull(ShadowDialog.getLatestDialog())
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.onNodeWithText("1 2 3 4").assertIsDisplayed()
    }

    @Test
    fun `OK closes the PIN on a TV, and the buttons under it do nothing`() {
        remote()
        start()
        showPin("1234")
        rule.onNodeWithText("Type this code on your iPhone, iPad or Mac").assertIsDisplayed().assertIsFocused()
        rule.onNode(isRoot() and hasAnyDescendant(hasText("1 2 3 4"))).performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        assertNull(viewModel.pinCode.value)
        assertEquals(ServerState.RUNNING, viewModel.serverState.value)
        rule.onNodeWithText("Stop").assertIsFocused()
    }

    @Test
    fun `Back closes the PIN on a TV`() {
        remote()
        start()
        showPin("1234")
        rule.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertNull(viewModel.pinCode.value)
        rule.onNodeWithText("Living room").assertIsDisplayed()
    }

    // a new PIN can come after wrong tries
    @Test
    fun `a TV shows a PIN that changes, and closes when the sender starts`() {
        remote()
        start()
        showPin("1234")
        showPin("9075")
        rule.onNodeWithText("9 0 7 5").assertIsDisplayed()
        rule.onNodeWithText("1 2 3 4").assertDoesNotExist()
        // the service takes the PIN away when sound, picture or video starts
        state<String?>("pinCode", null)
        rule.waitForIdle()
        rule.onNodeWithText("9 0 7 5").assertDoesNotExist()
        rule.onNodeWithText("Stop").assertIsFocused()
    }

    private fun pinPicture(name: String, tv: Boolean, dark: Boolean = true, black: Boolean = false) {
        if (tv) remote()
        start(dark, black)
        showPin("4071")
        picture(name, ShadowDialog.getLatestDialog().window!!.decorView)
    }

    @Test fun `PIN on a TV`() = pinPicture("tv-pin-dark", tv = true)
    @Test fun `PIN on a TV in the light theme`() = pinPicture("tv-pin-light", tv = true, dark = false)
    @Test fun `PIN on a TV in the black theme`() = pinPicture("tv-pin-black", tv = true, black = true)

    @Test
    @Config(sdk = [28])
    fun `the PIN on a TV fits with a large system font`() {
        RuntimeEnvironment.setFontScale(2f)
        pinPicture("tv-pin-large-font", tv = true)
        listOf("4 0 7 1", "Type this code on your iPhone, iPad or Mac").forEach {
            val size = rule.onNodeWithText(it, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().size
            // a text that is cut or has a second line takes the full width between the edges
            assertTrue("$it: $size", size.width < 1920 - 2 * 96)
        }
    }

    // the dialog stays on a phone, and a screen reader reads the digits one by one
    @Test
    @Config(qualifiers = PHONE)
    fun `PIN on a phone`() {
        pinPicture("phone-pin-dark", tv = false)
        rule.onNodeWithText("AirPlay PIN").assertIsDisplayed()
        rule.onNodeWithText("4071").assertContentDescriptionEquals("4 0 7 1")
    }

    @Test @Config(qualifiers = PHONE) fun `PIN on a phone in the light theme`() = pinPicture("phone-pin-light", tv = false, dark = false)
    @Test @Config(qualifiers = PHONE) fun `PIN on a phone in the black theme`() = pinPicture("phone-pin-black", tv = false, black = true)

    private val overlayLine = "Display over other apps"
    private val overlayCommand = "SYSTEM_ALERT_WINDOW allow"

    private fun startWithoutOverlay(dark: Boolean = true, black: Boolean = false) {
        ShadowSettings.setCanDrawOverlays(false)
        start(dark, black)
    }

    @Test
    fun `a TV asks for the permission to open for a sender, and the remote closes that for good`() {
        remote()
        startWithoutOverlay()
        rule.onNodeWithText(overlayLine, substring = true).assertIsDisplayed()
        rule.onNodeWithText("Stop").assertIsFocused()
        rule.onNodeWithText(overlayCommand, substring = true).assertDoesNotExist()
        picture("tv-overlay-dark")
        keys("d")
        rule.onNodeWithText("Open settings").assertIsFocused()
        keys("r")
        rule.onNodeWithText("No thanks").assertIsFocused()
        keys("o")
        rule.onNodeWithText(overlayLine, substring = true).assertDoesNotExist()
        rule.onNodeWithText("Stop").assertIsFocused()
        assertEquals(false to true, viewModel.pref(Prefs.ASK_OVERLAY).value to viewModel.pref(Prefs.LAUNCH_ON_CONNECT).value)
    }

    @Test
    fun `the line goes away with the permission, and a try without success shows the ADB command`() {
        remote()
        startWithoutOverlay()
        keys("do")
        val opened = shadowOf(rule.activity).nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION to "package:${rule.activity.packageName}", opened.action to opened.dataString)
        rule.onNodeWithText("adb shell appops set ${rule.activity.packageName} $overlayCommand", substring = true).assertIsDisplayed()
        picture("tv-overlay-command")
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        ShadowSettings.setCanDrawOverlays(true)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.onNodeWithText(overlayLine, substring = true).assertDoesNotExist()
        rule.onNodeWithText("Stop").assertIsFocused()
    }

    // Fire OS can have no such screen
    @Test
    fun `without a system screen the button shows the ADB command`() {
        remote()
        startWithoutOverlay()
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).checkActivities(true)
        keys("do")
        assertNull(shadowOf(rule.activity).nextStartedActivity)
        rule.onNodeWithText(overlayCommand, substring = true).assertIsDisplayed()
    }

    @Test
    fun `no question for the permission while the app does not open for a sender`() {
        viewModel.set(Prefs.LAUNCH_ON_CONNECT, false)
        startWithoutOverlay()
        rule.onNodeWithText(overlayLine, substring = true).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [28])
    fun `Android 9 needs no permission to open for a sender`() {
        startWithoutOverlay()
        rule.onNodeWithText("Living room").assertIsDisplayed()
        rule.onNodeWithText(overlayLine, substring = true).assertDoesNotExist()
    }

    private fun overlayPicture(name: String, dark: Boolean = true, black: Boolean = false) {
        startWithoutOverlay(dark, black)
        rule.onNodeWithText(overlayLine, substring = true).assertIsDisplayed()
        picture(name)
    }

    @Test fun `overlay line on a TV in the light theme`() { remote(); overlayPicture("tv-overlay-light", dark = false) }
    @Test fun `overlay line on a TV in the black theme`() { remote(); overlayPicture("tv-overlay-black", black = true) }
    @Test @Config(qualifiers = PHONE) fun `overlay line on a phone`() = overlayPicture("phone-overlay-dark")
    @Test @Config(qualifiers = PHONE) fun `overlay line on a phone in the light theme`() = overlayPicture("phone-overlay-light", dark = false)
    @Test @Config(qualifiers = PHONE) fun `overlay line on a phone in the black theme`() = overlayPicture("phone-overlay-black", black = true)

    @Test
    fun `a receiver without a name shows the name of the device`() {
        remote()
        Settings.Global.putString(rule.activity.contentResolver, Settings.Global.DEVICE_NAME, "Bedroom TV")
        viewModel.set(Prefs.SERVER_NAME, "")
        start()
        rule.onNodeWithText("Bedroom TV").assertIsDisplayed()
    }

    private val updateLine = "Version 99.0.1 is available"

    // a known version, and no further check: no server runs here
    private fun knownVersion(notice: Boolean = true) {
        Updates.api = "http://127.0.0.1:1/"
        viewModel.set(Prefs.UPDATE_DAY, "9999-12-31")
        viewModel.set(Prefs.UPDATE_VERSION, "99.0.1")
        viewModel.set(Prefs.UPDATE_NOTICE, notice)
    }

    @Test
    fun `a TV shows a new version with its address and code, and the remote skips it`() {
        remote()
        knownVersion()
        start()
        rule.onNodeWithText(updateLine, substring = true).assertIsDisplayed()
        rule.onNodeWithText("github.com/elfensky/luftspiel/releases", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("QR code for the releases page on GitHub").assertIsDisplayed()
        rule.onNodeWithText("Open release page").assertDoesNotExist()
        rule.onNodeWithText("Stop").assertIsFocused()
        picture("tv-update-line")
        keys("d")
        rule.onNodeWithText("Skip this version").assertIsFocused()
        keys("o")
        rule.onNodeWithText(updateLine, substring = true).assertDoesNotExist()
        rule.onNodeWithText("Stop").assertIsFocused()
        assertNull("a TV must not open a browser", shadowOf(rule.activity).nextStartedActivity)
        // the next version shows again
        viewModel.set(Prefs.UPDATE_VERSION, "99.0.2")
        rule.waitForIdle()
        rule.onNodeWithText("Version 99.0.2 is available", substring = true).assertIsDisplayed()
    }

    // the answer can come while the user is on the way to the settings: OK must not stop the receiver then
    @Test
    fun `a new version does not move the focus`() {
        remote()
        knownVersion()
        viewModel.set(Prefs.UPDATE_VERSION, "")
        start()
        keys("r")
        viewModel.set(Prefs.UPDATE_VERSION, "99.0.1")
        rule.waitForIdle()
        rule.onNodeWithText(updateLine, substring = true).assertIsDisplayed()
        rule.onNodeWithText("Settings").assertIsFocused()
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `a phone opens the release page for a new version`() {
        knownVersion()
        start()
        rule.onNodeWithText(updateLine, substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("QR code for the releases page on GitHub").assertDoesNotExist()
        picture("phone-update-line")
        rule.onNodeWithText("Open release page").performClick()
        assertEquals("https://github.com/elfensky/luftspiel/releases", shadowOf(rule.activity).nextStartedActivity.dataString)
        rule.onNodeWithText("Skip this version").performClick()
        rule.onNodeWithText(updateLine, substring = true).assertDoesNotExist()
        assertEquals("99.0.1", viewModel.pref(Prefs.UPDATE_SKIPPED).value)
    }

    @Test
    fun `the start screen has no line for a new version while the switch is off`() {
        knownVersion(notice = false)
        start()
        rule.onNodeWithText("Living room").assertIsDisplayed()
        rule.onNodeWithText(updateLine, substring = true).assertDoesNotExist()
    }

    @Test
    fun `the start screen asks for a new version only with the switch on`() {
        Updates.api = "http://127.0.0.1:1/"
        start()
        assertEquals("", viewModel.pref(Prefs.UPDATE_DAY).value)
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Tell me about new versions").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("", viewModel.pref(Prefs.UPDATE_DAY).value)
        back()
        assertTrue(viewModel.pref(Prefs.UPDATE_DAY).value.isNotEmpty())
    }

    @Test
    fun `the settings of a TV show the version and the code for a new one`() {
        remote()
        knownVersion(notice = false)
        start()
        keys("ro")
        rule.onNodeWithText("Version ${BuildConfig.VERSION_NAME}.", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Check for updates").requestFocus()
        keys("d")
        rule.onNodeWithText(updateLine).assertIsFocused().assertIsDisplayed()
        rule.onNodeWithContentDescription("QR code for the releases page on GitHub").assertIsDisplayed()
        picture("tv-update-settings")
        keys("o")
        assertNull("a TV must not open a browser", shadowOf(rule.activity).nextStartedActivity)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `the settings of a phone say when GitHub gives no answer`() {
        Updates.api = "http://127.0.0.1:1/"
        start()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Check for updates").performScrollTo().performClick()
        rule.waitUntil(10_000) { shadowOf(Looper.getMainLooper()).idle(); viewModel.updateCheck.value == UpdateCheck.FAILED }
        rule.onNodeWithText("no valid answer", substring = true).assertExists()
        rule.onNodeWithText("Tell me about new versions").performScrollTo()
        picture("phone-update-settings")
        viewModel.set(Prefs.UPDATE_VERSION, "99.0.1")
        rule.waitForIdle()
        rule.onNodeWithText(updateLine).performScrollTo().performClick()
        assertEquals("https://github.com/elfensky/luftspiel/releases", shadowOf(rule.activity).nextStartedActivity.dataString)
    }

    @Test
    fun `an app from F-Droid has no row and no line for updates`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.packageManager.setInstallerPackageName(app.packageName, "org.fdroid.fdroid")
        knownVersion()
        start()
        rule.onNodeWithText(updateLine, substring = true).assertDoesNotExist()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Check for updates").assertDoesNotExist()
        rule.onNodeWithText("Tell me about new versions").assertDoesNotExist()
    }
}
