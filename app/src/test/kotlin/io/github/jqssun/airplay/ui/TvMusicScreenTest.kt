package io.github.jqssun.airplay.ui

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.audio.DacpPlayer
import io.github.jqssun.airplay.audio.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvMusicScreenTest {

    private val cover = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.rgb(226, 86, 47))
        Canvas(this).drawRect(0f, 0f, 600f, 200f, android.graphics.Paint().apply { color = Color.rgb(243, 231, 211) })
    }
    private var track by mutableStateOf(TrackInfo("Paper Lanterns", "Ilse Marlowe", "Quarter Turns", coverArt = cover))
    private var exits = 0
    private var side = Prefs.SWAP
    private var blend = true
    private var direction = LayoutDirection.Ltr
    private val player = DacpPlayer(
        Looper.getMainLooper(), { playerCalls++; null },
        { DacpPlayer.Snapshot(track, null, durationMs = 234_000, playing = true, active = true) },
        { 89_000 }, {}
    )
    private var playerCalls = 0

    private val rule = createAndroidComposeRule<ComponentActivity>()

    // the activity of the rule is not in the app's manifest
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<android.app.Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }).around(rule)

    private fun start(fontScale: Float = 1f) {
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale), LocalLayoutDirection provides direction
            ) {
                TvMusicScreen(track, player, {}, {}, { exits++ }, side, blend = blend)
            }
        }
        idle(2_000)
    }

    private fun idle(ms: Long) = rule.mainClock.advanceTimeBy(ms)

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        idle(1_500)
    }

    private fun ok() = key(Key.DirectionCenter)

    private fun key(key: Key) {
        rule.onRoot().performKeyInput { pressKey(key) }
        idle(1_500)
    }

    // the picture is in build/tv-music for a look by eye
    private fun picture(name: String): Bitmap {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bmp)) }
        val file = File("build/tv-music/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }

    private fun Bitmap.coverSide(): String {
        val cream = Color.rgb(243, 231, 211)
        return listOf(20 to "left", width - 20 to "right").filter { getPixel(it.first, 100) == cream }.joinToString { it.second }
    }

    @Test
    fun `the cover fills the height and changes side with the track`() {
        start()
        val first = picture("playing")
        track = track.copy(title = "Above the Fog Line")
        idle(3_000)
        val second = picture("next-track")
        assertEquals(listOf("left", "right"), listOf(first.coverSide(), second.coverSide()))
        // edge to edge: the lower colour of the cover reaches the last line
        assertEquals(cover.getPixel(0, 599), first.getPixel(20, first.height - 2))
    }

    // blue on the left, yellow on the right
    private val twoColours = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.BLUE)
        Canvas(this).drawRect(300f, 0f, 600f, 600f, android.graphics.Paint().apply { color = Color.YELLOW })
    }

    @Test
    fun `the cover goes over into the area beside it without a line`() {
        track = track.copy(coverArt = twoColours)
        side = Prefs.LEFT
        start()
        val left = picture("blend-light")
        assertEquals(List(3) { Color.YELLOW }, listOf(-3, 0, 3).map { left.getPixel(left.height + it, 100) })
    }

    @Test
    fun `the area takes the edge that it touches`() {
        track = track.copy(coverArt = twoColours)
        side = Prefs.RIGHT
        start()
        assertEquals(Color.BLUE, picture("blend-dark").getPixel(100, 100))
    }

    @Test
    fun `from right to left the first cover is on the right`() {
        track = track.copy(coverArt = twoColours)
        side = Prefs.LEFT
        direction = LayoutDirection.Rtl
        start()
        assertEquals(Color.BLUE, picture("blend-rtl").getPixel(100, 100))
    }

    @Test
    fun `without blending the area is darker and has a clear edge`() {
        track = track.copy(coverArt = twoColours)
        side = Prefs.LEFT
        blend = false
        start()
        val image = picture("separate")
        assertEquals(Color.YELLOW, image.getPixel(image.height - 3, 100))
        assertTrue(Color.luminance(image.getPixel(image.height + 3, 100)) <= 0.11f)
    }

    @Test
    fun `an album that arrives after the title does not change the side again`() {
        start()
        val text = rule.onNodeWithText("Paper Lanterns").getBoundsInRoot().left
        track = track.copy(title = "Second", album = "")
        idle(2_000)
        val moved = rule.onNodeWithText("Second").getBoundsInRoot().left
        track = track.copy(album = "Late")
        idle(2_000)
        assertTrue("$text $moved", text != moved)
        assertEquals(moved, rule.onNodeWithText("Second").getBoundsInRoot().left)
    }

    @Test
    fun `with a fixed side the cover stays there for the next track`() {
        side = Prefs.RIGHT
        start()
        val first = picture("right").coverSide()
        track = track.copy(title = "Above the Fog Line")
        idle(3_000)
        assertEquals(listOf("right", "right"), listOf(first, picture("right-next").coverSide()))
    }

    @Test
    fun `a key shows the controls without a press, the next one presses, and they go away`() {
        start()
        key(Key.DirectionUp)
        picture("controls")
        val pressesOfTheWakeKey = playerCalls
        ok()
        idle(6_000)
        rule.onNodeWithContentDescription("Play/Pause").assertDoesNotExist()
        assertEquals(listOf(0, 1), listOf(pressesOfTheWakeKey, playerCalls))
    }

    // Google's rule TV-PC
    @Test
    fun `OK pauses at the first press, and the next OK continues`() {
        start()
        ok()
        rule.onNodeWithContentDescription("Play/Pause").assertIsFocused()
        assertEquals(1, playerCalls)
        ok()
        assertEquals(2, playerCalls)
    }

    @Test
    fun `back hides the controls first and leaves second`() {
        start()
        ok()
        back()
        val afterFirst = exits
        back()
        assertEquals(listOf(0, 1), listOf(afterFirst, exits))
    }

    @Test
    fun `long title and no cover`() {
        track = TrackInfo(
            "Piano Concerto No. 2 in C minor, Op. 18: II. Adagio sostenuto – Più animato – Tempo I",
            "Marta Oyelaran, Tomas Lindqvist & Kammerorkester Elbufer", "Concertos for Piano and Orchestra (Live)",
            coverArt = cover
        )
        start()
        picture("long-title")
        track = TrackInfo("Ой, то не вечер", "Family recordings", "Summer 1994")
        idle(3_000)
        assertEquals("", picture("no-cover").coverSide())
    }

    @Test
    fun `without a cover the text changes sides with the track`() {
        track = TrackInfo("One", album = "A")
        start()
        val first = rule.onNodeWithText("One").getBoundsInRoot().left
        track = TrackInfo("Two", album = "A")
        idle(3_000)
        assertEquals(listOf(true, true), listOf(first > 240.dp, rule.onNodeWithText("Two").getBoundsInRoot().left < 60.dp))
    }

    @Test
    fun `large system text leaves room for the progress line and the times`() {
        track = TrackInfo("Three wide lines of large text and no cover here", "One artist, a second artist, a third artist, a choir and a chamber orchestra", "Album")
        start(fontScale = 2f)
        ok()
        picture("large-text")
        assertTrue(rule.onNodeWithText("3:54").getBoundsInRoot().bottom < 520.dp)
        assertTrue(rule.onNodeWithText("3:54").getBoundsInRoot().height > 10.dp)
    }
}
