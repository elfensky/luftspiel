package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.audio.TrackInfo
import io.github.jqssun.airplay.ui.theme.accentField
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** Mirroring and AirPlay video have their own screens; without a title or a cover there is nothing to show. */
internal fun showsTvMusic(
    tv: Boolean, audioOnly: Boolean, connected: Boolean, mirroring: Boolean, video: Boolean, hasTrack: Boolean,
): Boolean = tv && audioOnly && connected && !mirroring && !video && hasTrack

/** With [Prefs.SWAP], no edge stays in one place for longer than a track or ten minutes (burn-in protection). */
internal fun coverOnRight(side: String, trackNumber: Int, shownMs: Long): Boolean = when (side) {
    Prefs.LEFT -> false
    Prefs.RIGHT -> true
    else -> (trackNumber + shownMs / SIDE_SWAP_MS) % 2 == 1L
}

/** The most characteristic colour of a cover, dark enough for white text. */
internal fun coverColor(pixels: IntArray): Color {
    // 3 bits per channel: count and channel sums per bucket
    val sums = Array(512) { IntArray(4) }
    for (p in pixels) {
        val r = p shr 16 and 0xFF
        val g = p shr 8 and 0xFF
        val b = p and 0xFF
        val s = sums[(r shr 5 shl 6) or (g shr 5 shl 3) or (b shr 5)]
        s[0]++; s[1] += r; s[2] += g; s[3] += b
    }
    fun score(s: IntArray): Float {
        val max = maxOf(s[1], s[2], s[3])
        val saturation = if (max == 0) 0f else 1f - minOf(s[1], s[2], s[3]).toFloat() / max
        return s[0] * (0.25f + saturation)
    }
    val best = sums.maxBy(::score)
    var c = Color(best[1] / best[0], best[2] / best[0], best[3] / best[0])
    while (c.luminance() > MAX_LUMINANCE) c = Color(c.red * 0.96f, c.green * 0.96f, c.blue * 0.96f)
    return c
}

/** Length of a title in Latin letters: a Chinese, Japanese or Korean character is about twice as wide. */
internal fun titleWidth(title: String): Int = title.length + title.count { it.code >= 0x2E80 }

/** The one colour that fills most of an edge, or null if the edge has no such colour. */
internal fun edgeColor(edge: IntArray): Color? {
    fun List<Int>.mean() = IntArray(3) { c -> sumOf { it shr (16 - 8 * c) and 0xFF } / size }
    // 3 bits per channel
    val main = edge.groupBy { it and 0xE0E0E0 }.values.maxBy { it.size }.mean()
    // noise can put one colour in several buckets, so count by distance
    val near = edge.filter { p -> main.indices.all { c -> abs((p shr (16 - 8 * c) and 0xFF) - main[c]) <= EDGE_NOISE } }
    return if (near.size < edge.size * EDGE_SHARE) null else near.mean().let { (r, g, b) -> Color(r, g, b) }
}

private fun contrast(a: Color, b: Color): Float =
    (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)

internal enum class CoverEdge { LEFT, RIGHT, BOTTOM }

/** The area beside a cover. With [blends], [color] is the colour of the cover's edge, so the two can join without a line. */
internal data class CoverField(val color: Color, val blends: Boolean = false) {
    /** White or black, the one with more contrast: at least 4.5:1 on every colour. */
    val content = if (color.luminance() > 0.179f) Color.Black else Color.White
    /** For less important text: paler only where that stays above 4.5:1. */
    val softContent = content.copy(alpha = 0.78f).let { if (contrast(it.compositeOver(color), color) >= 4.5f) it else content }
}

/** The field at [edge] of this cover, when the cover is cropped to [aspect]. */
internal fun Bitmap.coverField(edge: CoverEdge, blend: Boolean, aspect: Float = 1f): CoverField {
    val n = COLOR_SAMPLE_PX
    val w = (height * aspect).roundToInt().coerceIn(1, width)
    val h = (width / aspect).roundToInt().coerceIn(1, height)
    val visible = Rect(0, 0, w, h).apply { offset((width - w) / 2, (height - h) / 2) }
    val small = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
    Canvas(small).drawBitmap(this, visible, Rect(0, 0, n, n), Paint(Paint.FILTER_BITMAP_FLAG))
    val pixels = IntArray(n * n)
    small.getPixels(pixels, 0, n, 0, 0, n, n)
    if (!blend) return CoverField(coverColor(pixels))
    val strip = IntArray(2 * n) {
        val along = it % n
        val depth = it / n
        when (edge) {
            CoverEdge.LEFT -> pixels[along * n + depth]
            CoverEdge.RIGHT -> pixels[along * n + n - 1 - depth]
            CoverEdge.BOTTOM -> pixels[(n - 1 - depth) * n + along]
        }
    }
    return edgeColor(strip)?.let { CoverField(it, blends = true) } ?: CoverField(coverColor(pixels))
}

@Composable
internal fun rememberCoverField(art: Bitmap?, edge: CoverEdge, blend: Boolean, accent: String, aspect: Float = 1f): CoverField =
    remember(art, edge, blend, accent, aspect) { art?.coverField(edge, blend, aspect) ?: CoverField(accentField(accent)) }

/** The edge between the cover and the text beside it. [coverFirst]: the cover is before the text in the row. */
@Composable
internal fun innerEdge(coverFirst: Boolean): CoverEdge =
    if (coverFirst == (LocalLayoutDirection.current == LayoutDirection.Ltr)) CoverEdge.RIGHT else CoverEdge.LEFT

/** Fades these edges of a cover into the field, if the colours match. */
internal fun Modifier.blendInto(field: CoverField, vararg edges: CoverEdge): Modifier = if (!field.blends) this else drawWithContent {
    drawContent()
    edges.forEach { edge ->
        val (start, end) = when (edge) {
            CoverEdge.LEFT -> Offset(size.width * BLEND_DEPTH, 0f) to Offset.Zero
            CoverEdge.RIGHT -> Offset(size.width * (1 - BLEND_DEPTH), 0f) to Offset(size.width, 0f)
            CoverEdge.BOTTOM -> Offset(0f, size.height * (1 - BLEND_DEPTH)) to Offset(0f, size.height)
        }
        drawRect(Brush.linearGradient(listOf(field.color.copy(alpha = 0f), field.color), start, end))
    }
}

internal data class Progress(val positionMs: Long, val durationMs: Long, val playing: Boolean)

private data class Shown(val track: TrackInfo, val coverRight: Boolean)

/** Full-screen music for a landscape TV: the cover fills the height, the rest is one colour from the cover, if possible from its edge. */
@Composable
fun TvMusicScreen(
    track: TrackInfo,
    player: Player?,
    onScanBegin: (forward: Boolean) -> Unit,
    onScanEnd: () -> Unit,
    onExit: () -> Unit,
    coverSide: String,
    accent: String = Prefs.ACCENT.def,
    blend: Boolean = Prefs.BLEND_COVER.def,
) {
    val progress by player.progressState()

    // title and cover arrive one after the other: wait for both, so the old cover does not move with the new title
    var shown by remember { mutableStateOf(Shown(track, coverOnRight(coverSide, 0, 0))) }
    var trackNumber by remember { mutableIntStateOf(0) }
    var trackSince by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(track, coverSide) {
        if (track !== shown.track) delay(TRACK_SETTLE_MS)
        if (track.title != shown.track.title || track.artist != shown.track.artist) {
            trackNumber++
            trackSince = SystemClock.elapsedRealtime()
        }
        while (true) {
            shown = Shown(track, coverOnRight(coverSide, trackNumber, SystemClock.elapsedRealtime() - trackSince))
            delay(5_000)
        }
    }

    var controlsVisible by remember { mutableStateOf(false) }
    var controlsTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(progress.playing) {
        if (progress.playing) return@LaunchedEffect
        // a track change also reports a short pause
        delay(1_000)
        controlsVisible = true
    }
    LaunchedEffect(controlsVisible, controlsTick, progress.playing) {
        if (!controlsVisible || !progress.playing) return@LaunchedEffect
        delay(CONTROLS_HIDE_MS)
        controlsVisible = false
    }

    val rootFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    var playFocused by remember { mutableStateOf(false) }
    LaunchedEffect(controlsVisible) {
        if (controlsVisible) playFocus.requestFocusUntilLanded(attempts = 20) { playFocused }
        else rootFocus.requestFocusUntilLanded()
    }

    BackHandler { if (controlsVisible) controlsVisible = false else onExit() }

    val field = rememberCoverField(shown.track.coverArt, innerEdge(!shown.coverRight), blend, accent)
    val fieldColor by animateColorAsState(field.color, tween(FADE_MS), label = "field")
    val playPause: () -> Unit = { player?.run { if (playWhenReady) pause() else play() } }
    // the key that wakes the controls must not also press the button that then gets the focus
    var wakeKey by remember { mutableStateOf<Key?>(null) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(fieldColor)
            .onPreviewKeyEvent { e ->
                if (e.key in PASS_KEYS) return@onPreviewKeyEvent false
                if (e.key == wakeKey) {
                    if (e.type == KeyEventType.KeyUp) wakeKey = null
                    return@onPreviewKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                controlsTick++
                if (controlsVisible) return@onPreviewKeyEvent false
                controlsVisible = true
                // a media key also does its own job
                if (e.key in MEDIA_KEYS) return@onPreviewKeyEvent false
                // Google's rule TV-PC: OK pauses at the first press
                if (e.key in OK_KEYS) playPause()
                wakeKey = e.key
                true
            }
            .focusRequester(rootFocus)
            .focusable()
            .pointerInput(Unit) { detectTapGestures { controlsTick++; controlsVisible = true } }
    ) {
        val textWidth = if (shown.track.coverArt == null) maxWidth * (1 - NO_COVER_SPACE) else maxWidth - maxHeight
        Crossfade(shown, animationSpec = tween(FADE_MS), label = "track") { s ->
            // the track that fades out keeps its own colours
            val edge = innerEdge(!s.coverRight)
            val ownField = rememberCoverField(s.track.coverArt, edge, blend, accent)
            CompositionLocalProvider(LocalContentColor provides ownField.content) {
                Row(Modifier.fillMaxSize()) {
                    if (!s.coverRight) Cover(s.track.coverArt, Modifier.blendInto(ownField, edge))
                    TrackText(s, ownField, progress, controlsVisible, Modifier.weight(1f).fillMaxHeight())
                    if (s.coverRight) Cover(s.track.coverArt, Modifier.blendInto(ownField, edge))
                }
            }
        }
        CompositionLocalProvider(LocalContentColor provides field.content) { AnimatedVisibility(
            controlsVisible,
            modifier = Modifier
                .align(if (shown.coverRight) Alignment.BottomStart else Alignment.BottomEnd)
                .width(textWidth),
            enter = fadeIn(), exit = fadeOut()
        ) {
            Row(
                // the outer buttons have invisible padding: move the row out by it, so the icons line up with the text
                modifier = Modifier.padding(shown.textPadding()).offset(x = (-12).dp).padding(bottom = PROGRESS_HEIGHT + 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RoundButton(
                    Icons.Default.FastRewind, stringResource(R.string.cd_rewind),
                    onPress = { onScanBegin(false) }, onRelease = onScanEnd
                )
                RoundButton(
                    Icons.Default.SkipPrevious, stringResource(R.string.cd_previous),
                    onPress = { player?.seekToPreviousMediaItem() }
                )
                RoundButton(
                    if (progress.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    stringResource(R.string.cd_play_pause),
                    onPress = playPause,
                    size = 60.dp,
                    modifier = Modifier.focusRequester(playFocus).onFocusChanged { playFocused = it.isFocused }
                )
                RoundButton(
                    Icons.Default.SkipNext, stringResource(R.string.cd_next),
                    onPress = { player?.seekToNextMediaItem() }
                )
                RoundButton(
                    Icons.Default.FastForward, stringResource(R.string.cd_fast_forward),
                    onPress = { onScanBegin(true) }, onRelease = onScanEnd
                )
            }
        } }
    }
}

@Composable
internal fun Player?.progressState(): State<Progress> = produceState(progress(), this) {
    while (true) {
        value = progress()
        delay(500)
    }
}

/** A line, not a slider: AirPlay music has no command to move to a position. */
@Composable
internal fun ProgressLine(progress: Progress) {
    val fraction = (progress.positionMs.toFloat() / progress.durationMs).coerceIn(0f, 1f)
    val color = LocalContentColor.current
    Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(color.copy(alpha = 0.26f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(color))
    }
}

private fun Player?.progress() = Progress(
    positionMs = this?.currentPosition ?: 0,
    durationMs = this?.duration?.coerceAtLeast(0) ?: 0,
    playing = this?.playWhenReady ?: true,
)

// 48 dp to the edge of the TV (overscan-safe), 36 dp to the cover
private fun Shown.textPadding() = PaddingValues(
    start = if (coverRight) 48.dp else 36.dp,
    end = if (coverRight) 36.dp else 48.dp,
    top = 48.dp,
    bottom = 48.dp,
)

@Composable
private fun Cover(art: Bitmap?, modifier: Modifier) {
    // empty space instead, so the text still changes sides (burn-in)
    if (art == null) return Spacer(Modifier.fillMaxWidth(NO_COVER_SPACE))
    Image(
        bitmap = remember(art) { art.asImageBitmap() },
        contentDescription = stringResource(R.string.cd_cover_art),
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true).then(modifier)
    )
}

@Composable
private fun TrackText(s: Shown, field: CoverField, progress: Progress, controlsVisible: Boolean, modifier: Modifier) {
    val track = s.track
    val title = track.title.ifEmpty { stringResource(R.string.unknown_track) }
    // shortcut: size by title length, not by measured text; measure it if a title is ever cut on a real TV
    val (titleSize, titleLines) = when {
        track.coverArt == null -> if (titleWidth(title) <= 48) 64 to 3 else 44 to 4
        titleWidth(title) <= 24 -> 44 to 3
        titleWidth(title) <= 48 -> 36 to 4
        else -> 28 to 6
    }
    val controlsHeight by animateDpAsState(if (controlsVisible) 76.dp else 0.dp, label = "controls")
    Column(modifier.padding(s.textPadding()), verticalArrangement = Arrangement.Bottom) {
        Text(
            title,
            fontSize = titleSize.sp, lineHeight = (titleSize * 1.12f).sp, fontWeight = FontWeight.Bold,
            maxLines = titleLines, overflow = TextOverflow.Ellipsis,
            // with large system text, the title loses a line before the progress line loses its place
            modifier = Modifier.weight(1f, fill = false),
            style = androidx.compose.ui.text.TextStyle(lineBreak = LineBreak.Heading)
        )
        if (track.artist.isNotEmpty()) {
            Text(
                track.artist,
                fontSize = if (titleSize == 28) 18.sp else 22.sp, lineHeight = 28.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp)
            )
        }
        if (track.album.isNotEmpty()) {
            Text(
                track.album,
                color = field.softContent, fontSize = 17.sp, lineHeight = 22.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Spacer(Modifier.height(24.dp + controlsHeight))
        Column(Modifier.height(PROGRESS_HEIGHT).wrapContentHeight(Alignment.Top, unbounded = true)) {
            if (progress.durationMs > 0) {
                ProgressLine(progress)
                AnimatedVisibility(controlsVisible, enter = fadeIn(), exit = fadeOut()) {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatVideoTime(progress.positionMs), fontSize = 14.sp)
                        Text(formatVideoTime(progress.durationMs), fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

/** With [onRelease], the button acts while it is held: rewind and fast forward run until the release. */
@Composable
internal fun RoundButton(
    icon: ImageVector,
    description: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    onRelease: (() -> Unit)? = null,
    size: Dp = 48.dp,
    filled: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    val color = LocalContentColor.current
    val onColor = if (color == Color.Black) Color.White else Color.Black
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    fun hold(down: Boolean) {
        if (held == down) return
        held = down
        if (down) press() else release?.invoke()
    }
    // the sender would scan without end if the button goes away while it is held
    DisposableEffect(Unit) { onDispose { hold(false) } }
    Box(
        modifier = modifier
            .size(size)
            .onFocusChanged { focused = it.isFocused; if (!focused) hold(false) }
            .semantics { contentDescription = description; role = Role.Button; onClick { hold(true); hold(false); true } }
            .onKeyEvent { e ->
                if (e.key !in OK_KEYS) return@onKeyEvent false
                hold(e.type == KeyEventType.KeyDown)
                true
            }
            .focusable()
            .pointerInput(Unit) {
                // a scroll that starts on a button must not skip the track
                if (onRelease == null) detectTapGestures { press() }
                else detectTapGestures(onPress = {
                    hold(true)
                    try { awaitRelease() } finally { hold(false) }
                })
            }
            .clip(CircleShape)
            .background(if (focused || filled) color else Color.Transparent)
            .border(3.dp, if (focused && filled) Color.Gray else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, Modifier.size(size * 0.56f), tint = if (focused || filled) onColor else color)
    }
}

private val OK_KEYS = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)
private val PASS_KEYS = setOf(Key.Back, Key.Escape, Key.VolumeUp, Key.VolumeDown, Key.VolumeMute)
private val MEDIA_KEYS = setOf(
    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause, Key.MediaNext, Key.MediaPrevious,
    Key.MediaFastForward, Key.MediaRewind, Key.MediaStop, Key.HeadsetHook
)

private val PROGRESS_HEIGHT = 28.dp

// white text then has a contrast of 7:1, and the paler album line stays above 4.5:1
private const val MAX_LUMINANCE = 0.10f
private const val COLOR_SAMPLE_PX = 56
// how much of an edge must have one colour, and how far a channel (0 to 255) can be from it
private const val EDGE_SHARE = 0.6f
private const val EDGE_NOISE = 24
private const val BLEND_DEPTH = 0.2f
private const val NO_COVER_SPACE = 0.25f
private const val SIDE_SWAP_MS = 10 * 60_000L
private const val TRACK_SETTLE_MS = 400L
private const val CONTROLS_HIDE_MS = 5_000L
private const val FADE_MS = 600
