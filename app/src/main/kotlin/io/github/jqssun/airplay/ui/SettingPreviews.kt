package io.github.jqssun.airplay.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.ui.theme.AirPlayTheme

// Drawn, not screenshots: the pictures follow the theme and the accent, and cannot get out of date.

internal typealias Picture = @Composable BoxScope.() -> Unit

/** What a switch does in one position. Without a [picture] the effect is not visible on a screen. */
internal class Effect(val text: String, val picture: Picture? = null)

internal class Choice<T>(val value: T, val label: String, val picture: Picture)

/** A small screen of a device. */
@Composable
internal fun MiniScreen(selected: Boolean = false, picture: Picture) {
    val shape = RoundedCornerShape(6.dp)
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(104.dp, 59.dp)
            .border(if (selected) 3.dp else 1.dp, if (selected) colors.primary else colors.outline, shape)
            .padding(if (selected) 3.dp else 1.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(colors.surfaceContainerHighest)
            // the text beside the picture says the same
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
        content = picture
    )
}

/** Both positions of a switch side by side, with the present one marked. */
@Composable
internal fun OffAndOn(checked: Boolean, off: Effect, on: Effect) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(off to R.string.chip_off, on to R.string.chip_on).forEachIndexed { i, (effect, label) ->
            val current = checked == (i == 1)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                effect.picture?.let { MiniScreen(current, it) }
                Text(
                    stringResource(label), style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                    color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(effect.text, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** A setting whose options are pictures. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> SettingPictures(title: String, description: String, value: T, options: List<Choice<T>>, onValueChange: (T) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Column {
                Text(description)
                Spacer(Modifier.height(8.dp))
                // the pictures line up with the text, the space for the focus is outside
                FlowRow(Modifier.offset(x = (-4).dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    options.forEach { o ->
                        val selected = o.value == value
                        val shape = RoundedCornerShape(10.dp)
                        Column(
                            Modifier
                                .dpadFocus(shape)
                                .clip(shape)
                                .selectable(selected, role = Role.RadioButton) { onValueChange(o.value) }
                                .padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            MiniScreen(selected, o.picture)
                            Text(
                                o.label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    )
}

/** The name of this receiver as a sender lists it. */
@Composable
internal fun NameOnSender(name: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
        Text(
            stringResource(R.string.preview_on_sender), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            Modifier.padding(top = 4.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp).clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Tv, null, Modifier.size(20.dp))
            Text(name, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** The start screen of a device, with or without the AirPlay mark. */
internal fun homeTiles(ready: Boolean? = null, afterStart: Boolean = false): Picture = {
    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(2) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(4) { Bar(Modifier.weight(1f).fillMaxHeight(), alpha = 0.3f) }
            }
        }
    }
    if (afterStart) Mark(Icons.Default.PowerSettingsNew, Modifier.align(Alignment.TopStart))
    if (ready != null) ReceiverMark(ready)
}

/** Another app in front, while this receiver runs or not. */
internal fun otherApp(ready: Boolean? = null): Picture = {
    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        listOf(0.5f, 1f, 1f, 0.7f).forEach { Bar(Modifier.fillMaxWidth(it).height(5.dp), alpha = 0.4f) }
    }
    if (ready != null) ReceiverMark(ready)
}

/** The start screen of this app: a large name and its buttons. */
internal val receiverScreen: Picture = { AppScreen() }

/** The picture of a sender on the whole screen. */
internal val sentPicture: Picture = { Scene() }

internal val pictureInApp: Picture = {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(6.dp)) {
        Row(Modifier.align(Alignment.TopEnd), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(2) { Bar(Modifier.size(14.dp, 5.dp), MaterialTheme.colorScheme.primary) }
        }
        Scene(Modifier.align(Alignment.Center).fillMaxHeight(0.55f).fillMaxWidth())
        Bar(Modifier.align(Alignment.BottomStart).size(40.dp, 5.dp))
    }
}

/** On a TV that cuts the edge: the picture loses its outer part, or an empty border does. Larger than in reality. */
internal fun overscan(border: Boolean): Picture = {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Scene(if (border) Modifier.padding(horizontal = 9.dp, vertical = 5.dp) else Modifier.requiredSize(170.dp, 96.dp))
    }
}

internal val pinCode: Picture = {
    Text("1234", fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = 4.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
}

/** The first and the second sender; one of them plays. */
internal fun twoSenders(secondPlays: Boolean): Picture = {
    Signs(
        Icons.Default.PhoneIphone to !secondPlays, null,
        Icons.Default.PhoneIphone to secondPlays, if (secondPlays) null else Icons.Default.Block
    )
}

/** Music of another app and of a sender. */
internal fun twoPlayers(otherPauses: Boolean): Picture = {
    Signs(
        Icons.Default.MusicNote to !otherPauses, if (otherPauses) Icons.Default.Pause else Icons.Default.PlayArrow,
        Icons.Default.Cast to true, Icons.Default.PlayArrow
    )
}

internal fun networks(all: Boolean): Picture = {
    Signs(Icons.Default.Wifi to all, if (all) null else Icons.Default.Block, Icons.Default.Usb to true, null)
}

internal fun remoteKeys(reachSender: Boolean): Picture = {
    Signs(Icons.Default.SettingsRemote to true, null, Icons.Default.PhoneIphone to reachSender, if (reachSender) Icons.Default.PlayArrow else Icons.Default.Block)
}

internal fun volumes(together: Boolean): Picture = {
    Column(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        listOf(Icons.Default.Tv to 0.7f, Icons.Default.PhoneIphone to if (together) 0.7f else 0.3f).forEach { (icon, level) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, null, Modifier.size(14.dp))
                Box(Modifier.weight(1f)) {
                    Bar(Modifier.fillMaxWidth().height(5.dp), alpha = 0.3f)
                    Bar(Modifier.fillMaxWidth(level).height(5.dp), MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/** The shape of the picture that a sender makes for this size. */
internal fun pictureShape(resolution: String): Picture = {
    val (w, h) = when (resolution) {
        Prefs.AUTO, Prefs.LANDSCAPE -> 16f to 9f
        Prefs.PORTRAIT -> 9f to 16f
        else -> resolution.split("x").let { it[0].toFloat() to it[1].toFloat() }
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Scene(Modifier.aspectRatio((w / h).coerceIn(0.2f, 5f), matchHeightConstraintsFirst = w / h < 104f / 58f))
    }
}

/** The positions of a moving ball in a sixth of a second. */
internal fun motion(fps: Int): Picture = {
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize().padding(10.dp)) {
        val steps = (fps / 6).coerceIn(2, 40)
        repeat(steps) { i ->
            val x = i / (steps - 1f)
            drawCircle(color.copy(alpha = 0.25f + 0.75f * x), 4.dp.toPx(), Offset(size.width * x, size.height * (1 - 3.2f * x * (1 - x))))
        }
    }
}

/** The start screen in one of the themes, or in two of them: light and dark. */
internal fun theme(theme: String, accent: String): Picture = {
    @Composable
    fun Part(dark: Boolean, modifier: Modifier) = Box(modifier) {
        AirPlayTheme(darkTheme = dark, black = theme == Prefs.BLACK, accent = accent) { AppScreen() }
    }
    if (theme == Prefs.AUTO) Row { Part(false, Modifier.weight(1f)); Part(true, Modifier.weight(1f)) }
    else Part(theme != Prefs.LIGHT, Modifier)
}

/** The music screen itself, small: same colours and same fade. */
internal fun music(blend: Boolean, coverRight: Boolean = false, swaps: Boolean = false): Picture = {
    val edge = innerEdge(!coverRight)
    val field = rememberCoverField(sampleCover, edge, blend, Prefs.ACCENT.def)
    val cover = @Composable {
        Image(
            remember { sampleCover.asImageBitmap() }, null,
            Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true).blendInto(field, edge)
        )
    }
    Row(Modifier.fillMaxSize().background(field.color)) {
        if (!coverRight) cover()
        Column(Modifier.weight(1f).fillMaxHeight().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom)) {
            if (swaps) Icon(Icons.Default.SwapHoriz, null, Modifier.size(18.dp), tint = field.content)
            Bar(Modifier.fillMaxWidth().height(6.dp), field.content)
            Bar(Modifier.fillMaxWidth(0.6f).height(4.dp), field.softContent)
        }
        if (coverRight) cover()
    }
}

private val sampleCover: Bitmap by lazy {
    Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).also { bitmap ->
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        Canvas(bitmap).run {
            drawColor(0xFFEBA63F.toInt())
            drawCircle(56f, 60f, 34f, paint.apply { color = 0xFF1D3557.toInt() })
            drawCircle(56f, 60f, 13f, paint.apply { color = 0xFFE63946.toInt() })
        }
    }
}

@Composable
private fun AppScreen() = Column(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)
) {
    Bar(Modifier.size(22.dp, 7.dp), MaterialTheme.colorScheme.primary)
    Spacer(Modifier.weight(1f))
    Bar(Modifier.fillMaxWidth(0.7f).height(8.dp), MaterialTheme.colorScheme.onBackground)
    Bar(Modifier.fillMaxWidth(0.45f).height(4.dp), MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Bar(modifier: Modifier, color: Color = MaterialTheme.colorScheme.onSurface, alpha: Float = 1f) =
    Box(modifier.background(color.copy(alpha = color.alpha * alpha), RoundedCornerShape(2.dp)))

/** Two things side by side: strong or pale, each with a small sign below. */
@Composable
private fun Signs(first: Pair<ImageVector, Boolean>, firstSign: ImageVector?, second: Pair<ImageVector, Boolean>, secondSign: ImageVector?) {
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        listOf(first to firstSign, second to secondSign).forEach { (thing, sign) ->
            val color = if (thing.second) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(thing.first, null, Modifier.size(26.dp), tint = color)
                if (sign != null) Icon(sign, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun Mark(icon: ImageVector, modifier: Modifier, size: Dp = 20.dp) = Icon(
    icon, null,
    modifier.padding(3.dp).size(size).background(MaterialTheme.colorScheme.primary, CircleShape).padding(4.dp),
    tint = MaterialTheme.colorScheme.onPrimary
)

@Composable
private fun BoxScope.ReceiverMark(ready: Boolean) {
    if (ready) Mark(Icons.Default.Cast, Modifier.align(Alignment.BottomEnd))
}

/** Sky, sun and hills. */
@Composable
private fun Scene(modifier: Modifier = Modifier) = Canvas(modifier.fillMaxSize()) {
    drawRect(Color(0xFF6FB7E9))
    drawCircle(Color(0xFFFFD65A), size.minDimension * 0.14f, Offset(size.width * 0.74f, size.height * 0.3f))
    fun hill(color: Color, from: Float, top: Float, to: Float) = drawPath(Path().apply {
        moveTo(size.width * from, size.height)
        lineTo(size.width * (from + to) / 2, size.height * top)
        lineTo(size.width * to, size.height)
        close()
    }, color)
    hill(Color(0xFF3E7D5A), 0.25f, 0.5f, 1f)
    hill(Color(0xFF2C5F46), 0f, 0.35f, 0.65f)
}

/** The tile of the app on a TV. */
internal fun launcherBanner(icon: String, minimal: Boolean): Picture = {
    Image(painterResource(when (icon) {
        Prefs.SUN -> if (minimal) R.drawable.banner_sun_minimal else R.drawable.banner_sun
        Prefs.LIGHT -> if (minimal) R.drawable.banner_light_minimal else R.drawable.banner_light
        Prefs.DARK -> if (minimal) R.drawable.banner_dark_minimal else R.drawable.banner_dark
        else -> if (minimal) R.drawable.banner_minimal else R.drawable.banner
    }), null, Modifier.fillMaxSize())
}

/** The icon of the app on a phone. */
internal fun launcherIcon(icon: String): Picture = {
    val (back, front) = when (icon) {
        Prefs.SUN -> Color(0xFF17393B) to R.drawable.ic_launcher_sun_foreground
        Prefs.LIGHT -> Color.White to R.drawable.ic_launcher_light_foreground
        Prefs.DARK -> Color.Black to R.drawable.ic_launcher_dark_foreground
        else -> Color(0xFF17393B) to R.drawable.ic_launcher_foreground
    }
    // a launcher shows 72 of the 108 units
    Box(Modifier.size(44.dp).clip(CircleShape).background(back), contentAlignment = Alignment.Center) {
        Image(painterResource(front), null, Modifier.requiredSize(66.dp))
    }
}
