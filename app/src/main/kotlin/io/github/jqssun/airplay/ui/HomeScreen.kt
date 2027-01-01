package io.github.jqssun.airplay.ui

import android.app.Activity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.Player
import io.github.jqssun.airplay.BuildConfig
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.Updates
import io.github.jqssun.airplay.audio.TrackInfo
import io.github.jqssun.airplay.deviceName
import io.github.jqssun.airplay.hasUpdateCheck
import io.github.jqssun.airplay.openLink
import io.github.jqssun.airplay.openOverlaySettings
import io.github.jqssun.airplay.service.AirPlayService.ServerState
import io.github.jqssun.airplay.ui.gestures.ServerVolumeState
import io.github.jqssun.airplay.ui.theme.PictureTheme
import io.github.jqssun.airplay.viewmodel.LocalNetworkAccess
import io.github.jqssun.airplay.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Space to the screen edge: a TV can cut off the outer 5 %. */
@Composable
internal fun edge(): Dp = if (isTv()) 48.dp else 24.dp

/** In the accent colour while it has the focus. */
@Composable
internal fun Pill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    selected: Boolean = false,
    container: Color = Color.Transparent,
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val strong = focused || filled
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .onFocusChanged { focused = it.isFocused }
            .clip(CircleShape)
            .background(if (strong) colors.primary else if (selected) colors.secondaryContainer else container)
            .border(3.dp, if (focused && filled) colors.outline else Color.Transparent, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            label,
            color = if (strong) colors.onPrimary else colors.onSurface,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

/** Title of a sub-screen. A TV remote has its own Back key, so the arrow is for touch only. */
@Composable
internal fun ScreenTitle(text: String, onBack: () -> Unit, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!isTv()) {
            IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back))
            }
        }
        Text(
            text, fontSize = 36.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() }
        )
        actions()
    }
}

@Composable
internal fun HomeScreen(
    viewModel: MainViewModel,
    player: Player?,
    video: @Composable () -> Unit,
    onFullscreen: () -> Unit,
    onPip: (() -> Unit)?,
    onLocalNetwork: () -> Unit,
    onMusicFullscreen: (() -> Unit)?,
    onSettings: () -> Unit,
    showAudioMode: Boolean,
) {
    val state by viewModel.serverState.collectAsState()
    val localNetwork by viewModel.localNetwork.collectAsState()
    val connections by viewModel.connectionCount.collectAsState()
    val setName by viewModel.pref(Prefs.SERVER_NAME).collectAsState()
    val serverName = setName.ifBlank { LocalContext.current.deviceName() }
    val idlePreview by viewModel.pref(Prefs.IDLE_PREVIEW).collectAsState()
    val mirroring by viewModel.mirroringActive.collectAsState()
    val debugEnabled by viewModel.pref(Prefs.DEBUG_ENABLED).collectAsState()
    val debugInfo by viewModel.debugInfo.collectAsState()
    val running = state == ServerState.RUNNING
    val grant = !running && localNetwork != LocalNetworkAccess.GRANTED
    val music = showAudioMode && running && connections > 0
    val tv = isTv()
    val openForSender by viewModel.pref(Prefs.LAUNCH_ON_CONNECT).collectAsState()
    val askOverlay by viewModel.pref(Prefs.ASK_OVERLAY).collectAsState()
    // one question at a time, and none under a picture
    val overlayLine = openForSender && askOverlay && !rememberCanAutoLaunch() && !grant && !mirroring
    val updateNotice by viewModel.pref(Prefs.UPDATE_NOTICE).collectAsState()
    val newest by viewModel.pref(Prefs.UPDATE_VERSION).collectAsState()
    val skipped by viewModel.pref(Prefs.UPDATE_SKIPPED).collectAsState()
    val context = LocalContext.current
    val updateLine = remember(context) { context.hasUpdateCheck() } && updateNotice && newest != skipped && Updates.isNewer(newest) &&
        !overlayLine && !grant && !mirroring
    LifecycleResumeEffect(Unit) {
        viewModel.checkForUpdateDaily()
        onPauseOrDispose { }
    }

    val startFocus = remember { FocusRequester() }
    var startFocused by remember { mutableStateOf(false) }
    LaunchedEffect(music, overlayLine) { if (tv) startFocus.requestFocusUntilLanded(attempts = 20) { startFocused } }
    // only when the line goes away: it can come while the user is on another button
    LaunchedEffect(updateLine) { if (tv && !updateLine) startFocus.requestFocusUntilLanded(attempts = 20) { startFocused } }

    val pills: @Composable (Color) -> Unit = { container ->
        val (label, action) = when {
            grant -> (if (localNetwork == LocalNetworkAccess.SETTINGS) R.string.btn_open_settings else R.string.btn_allow) to onLocalNetwork
            running -> R.string.btn_stop to viewModel::stopServer
            else -> R.string.btn_start to viewModel::startServer
        }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(stringResource(label), action, Modifier.focusRequester(startFocus).onFocusChanged { startFocused = it.isFocused }, filled = !tv && !music, container = container)
            Pill(stringResource(R.string.tab_settings), onSettings, container = container)
            if (music && onMusicFullscreen != null) {
                Pill(stringResource(R.string.cd_fullscreen), onMusicFullscreen, container = container)
            }
            if (running && mirroring && !music) {
                Pill(stringResource(R.string.cd_fullscreen), onFullscreen, container = container)
                if (onPip != null) Pill(stringResource(R.string.cd_pip), onPip, container = container)
            }
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (music) {
            NowPlaying(viewModel, player, pills)
        } else {
            val hasVideo = running && (mirroring || idlePreview)
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(edge())) {
                val wide = maxWidth > 600.dp
                // large text on a short screen scrolls
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = this.maxHeight)) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = if (wide) Alignment.TopEnd else Alignment.TopStart) {
                        pills(Color.Transparent)
                    }
                    Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = if (hasVideo) 16.dp else 0.dp)) {
                        if (hasVideo) {
                            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) { video() }
                            ResolutionLabel(viewModel, Modifier.align(Alignment.BottomEnd).padding(8.dp))
                        }
                    }
                    val longName = titleWidth(serverName)
                    val size = when {
                        hasVideo -> 28
                        longName <= 14 -> if (wide) 68 else 52
                        longName <= 28 -> if (wide) 52 else 40
                        else -> 34
                    }
                    Text(
                        serverName, fontSize = size.sp, lineHeight = (size * 1.1f).sp, fontWeight = FontWeight.Bold,
                        maxLines = 3, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        when {
                            grant -> stringResource(R.string.local_network_label)
                            state == ServerState.STOPPED -> stringResource(R.string.server_stopped)
                            state == ServerState.ERROR -> stringResource(R.string.error_starting_server)
                            connections > 0 -> stringResource(R.string.connected_count, connections)
                            else -> stringResource(R.string.waiting_for_connection)
                        },
                        color = if (grant || state == ServerState.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        fontSize = 22.sp, lineHeight = 28.sp, modifier = Modifier.padding(top = 12.dp)
                    )
                    val hint = when {
                        grant -> R.string.local_network_desc
                        !running || mirroring -> null
                        connections > 0 -> R.string.waiting_for_playback
                        else -> R.string.choose_name_hint
                    }
                    if (hint != null) {
                        Text(
                            stringResource(hint), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 17.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    if (overlayLine) OverlayLine(onClose = { viewModel.set(Prefs.ASK_OVERLAY, false) })
                    if (updateLine) UpdateLine(newest, onSkip = { viewModel.set(Prefs.UPDATE_SKIPPED, newest) })
                }
            }
        }
        if (debugEnabled && connections > 0) {
            DebugOverlay(debugInfo, Modifier.align(Alignment.CenterStart).safeDrawingPadding().padding(8.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverlayLine(onClose: () -> Unit) {
    val context = LocalContext.current
    var tried by rememberSaveable { mutableStateOf(false) }
    val openFocus = remember { FocusRequester() }
    val text = stringResource(R.string.overlay_line)
    Text(
        // the permission is still missing after a try: perhaps the system has no screen for it
        if (tried) text + "\n" + stringResource(R.string.overlay_command, context.packageName) else text,
        fontSize = 17.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp)
    )
    // "No thanks" is nearer to the buttons at the top, and it closes the line for good
    FlowRow(
        Modifier.focusProperties { onEnter = { openFocus.requestFocus() } }.focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val container = MaterialTheme.colorScheme.surfaceVariant
        Pill(stringResource(R.string.btn_open_settings), { context.openOverlaySettings(); tried = true }, Modifier.focusRequester(openFocus), container = container)
        Pill(stringResource(R.string.btn_no_thanks), onClose, container = container)
    }
}

/** A phone opens the page. A TV must not start a browser, so it shows the address and its code. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateLine(version: String, onSkip: () -> Unit) {
    // as in Donate: R8 then removes the texts and the code from the Google Play build
    if (BuildConfig.PLAY) return
    val context = LocalContext.current
    val url = stringResource(R.string.releases_url)
    val tv = isTv()
    val text = stringResource(R.string.update_available, version)
    Row(Modifier.padding(top = 24.dp), Arrangement.spacedBy(24.dp), Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(
                if (tv) text + ": " + url.removePrefix("https://") else text,
                fontSize = 17.sp, lineHeight = 22.sp, modifier = Modifier.padding(bottom = 8.dp)
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val container = MaterialTheme.colorScheme.surfaceVariant
                if (!tv) Pill(stringResource(R.string.btn_release_page), { context.openLink(url) }, container = container)
                Pill(stringResource(R.string.btn_skip_version), onSkip, container = container)
            }
        }
        if (tv) Image(painterResource(R.drawable.qr_releases), stringResource(R.string.update_qr), Modifier.size(160.dp))
    }
}

@Composable
private fun ResolutionLabel(viewModel: MainViewModel, modifier: Modifier) {
    val resolution by viewModel.videoResolution.collectAsState()
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(resolution) {
        show = resolution.isNotEmpty()
        delay(5000)
        show = false
    }
    if (show) Text(resolution, modifier, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
}

@Composable
private fun NowPlaying(viewModel: MainViewModel, player: Player?, pills: @Composable (Color) -> Unit) {
    val track by viewModel.trackInfo.collectAsState()
    val art = track.coverArt
    // the cover gives the colour, so this screen can be dark in the light theme and light in a dark one
    val window = (LocalContext.current as? Activity)?.window
    val lightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    fun darkIcons(on: Boolean) = window?.let { WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightStatusBars = on }
    DisposableEffect(window, lightTheme) { onDispose { darkIcons(lightTheme) } }
    val accent by viewModel.pref(Prefs.ACCENT).collectAsState()
    val blend by viewModel.pref(Prefs.BLEND_COVER).collectAsState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // too short for the cover above the controls: split screen, or large text on a small phone
        val short = maxHeight < 340.dp + 240.dp * LocalDensity.current.fontScale
        val beside = maxWidth > maxHeight || short
        val coverWidth = minOf(maxHeight, maxWidth - CONTROLS_WIDTH)
        val edge = if (beside) innerEdge(coverFirst = true) else CoverEdge.BOTTOM
        val field = rememberCoverField(art, edge, blend, accent, if (beside) coverWidth.coerceAtLeast(MIN_COVER) / maxHeight else 1f)
        val dark = field.content == Color.White
        // an effect with a coroutine runs after the one of the activity, which sets the icons from the theme
        LaunchedEffect(window, lightTheme, dark) { darkIcons(!dark) }
        PictureTheme(dark) { CompositionLocalProvider(LocalContentColor provides field.content) {
            Box(Modifier.fillMaxSize().background(field.color)) {
                if (beside) {
                    val showCover = art != null && coverWidth >= MIN_COVER
                    val insets = WindowInsetsSides.End + WindowInsetsSides.Vertical
                    Row(Modifier.fillMaxSize()) {
                        if (showCover) CoverImage(track, Modifier.fillMaxHeight().width(coverWidth).blendInto(field, edge))
                        Column(
                            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                                .heightIn(min = this@BoxWithConstraints.maxHeight)
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(if (showCover) insets else insets + WindowInsetsSides.Start))
                                .padding(horizontal = 36.dp, vertical = if (isTv()) 36.dp else 16.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            // the labels of the buttons line up with the title
                            Box(Modifier.offset(x = (-20).dp)) { pills(Color.Transparent) }
                            Column { TrackAndControls(viewModel, player, track, field, titleSize = 32) }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        // on a short screen the cover gets smaller, the controls keep their size
                        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                            val open = if (maxHeight < maxWidth) CoverEdge.entries.toTypedArray() else arrayOf(edge)
                            if (art != null) CoverImage(track, Modifier.align(Alignment.TopCenter).aspectRatio(1f).blendInto(field, *open))
                            Box(Modifier.safeDrawingPadding().padding(16.dp)) {
                                pills(if (art == null) Color.Transparent else (if (dark) Color.Black else Color.White).copy(alpha = 0.55f))
                            }
                        }
                        Column(
                            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                                .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 16.dp)
                        ) { TrackAndControls(viewModel, player, track, field, titleSize = 36) }
                    }
                }
            }
        } }
    }
}

@Composable
private fun CoverImage(track: TrackInfo, modifier: Modifier) {
    val art = track.coverArt ?: return
    Image(
        bitmap = remember(art) { art.asImageBitmap() },
        contentDescription = stringResource(R.string.cd_cover_art),
        contentScale = ContentScale.Crop,
        modifier = modifier
    )
}

@Composable
private fun TrackAndControls(viewModel: MainViewModel, player: Player?, track: TrackInfo, field: CoverField, titleSize: Int) {
    Text(
        track.title.ifEmpty { stringResource(R.string.unknown_track) },
        fontSize = titleSize.sp, lineHeight = (titleSize * 1.12f).sp, fontWeight = FontWeight.Bold,
        maxLines = 2, overflow = TextOverflow.Ellipsis
    )
    if (track.artist.isNotEmpty()) {
        Text(track.artist, fontSize = 18.sp, lineHeight = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
    }
    if (track.album.isNotEmpty()) {
        Text(
            track.album, color = field.softContent, fontSize = 15.sp, lineHeight = 20.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
    if (player == null) return
    val progress by player.progressState()
    Spacer(Modifier.height(20.dp))
    if (progress.durationMs > 0) {
        ProgressLine(progress)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatVideoTime(progress.positionMs), fontSize = 14.sp)
            Text(formatVideoTime(progress.durationMs), fontSize = 14.sp)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
    ) {
        RoundButton(
            Icons.Default.FastRewind, stringResource(R.string.cd_rewind),
            onPress = { viewModel.audioScanBegin(false) }, onRelease = viewModel::audioScanEnd
        )
        RoundButton(Icons.Default.SkipPrevious, stringResource(R.string.cd_previous), onPress = { player.seekToPreviousMediaItem() })
        RoundButton(
            if (progress.playing) Icons.Default.Pause else Icons.Default.PlayArrow, stringResource(R.string.cd_play_pause),
            onPress = { if (player.playWhenReady) player.pause() else player.play() },
            size = 64.dp, filled = !isTv()
        )
        RoundButton(Icons.Default.SkipNext, stringResource(R.string.cd_next), onPress = { player.seekToNextMediaItem() })
        RoundButton(
            Icons.Default.FastForward, stringResource(R.string.cd_fast_forward),
            onPress = { viewModel.audioScanBegin(true) }, onRelease = viewModel::audioScanEnd
        )
    }

    val synced by viewModel.pref(Prefs.SYNC_CLIENT_VOLUME).collectAsState()
    if (!synced) SenderVolume(viewModel, field.softContent)
    // the remote of a TV has its own volume keys
    else if (!isTv()) ReceiverVolume(field.softContent)
}

/** The service passes each change on to the sender. */
@Composable
private fun ReceiverVolume(labelColor: Color) {
    val context = LocalContext.current
    val serverVolume = remember { ServerVolumeState(context) }
    DisposableEffect(serverVolume) { serverVolume.handleLifecycle(this) }
    VolumeSlider(
        icon = rememberVectorPainter(Icons.AutoMirrored.Rounded.VolumeUp),
        label = stringResource(R.string.volume),
        labelColor = labelColor,
        value = serverVolume.percentage / 100f,
        onValueChange = { serverVolume.update((it * 100).roundToInt()) },
        onStep = { serverVolume.adjust(it > 0) }
    )
}

@Composable
private fun SenderVolume(viewModel: MainViewModel, labelColor: Color) {
    val clientVolume by viewModel.clientVolume.collectAsState()
    val clientAdjustable by viewModel.clientVolumeAdjustable.collectAsState()
    // sender reports back only after each dacp step
    var clientDrag by remember { mutableStateOf<Float?>(null) }
    val clientShown = clientDrag ?: clientVolume
    VolumeSlider(
        icon = painterResource(R.drawable.ic_upload),
        label = stringResource(R.string.volume_client),
        labelColor = labelColor,
        value = clientShown,
        enabled = clientAdjustable,
        onValueChange = { clientDrag = it; viewModel.setClientVolume(it) },
        onValueChangeFinished = { clientDrag = null },
        onStep = { viewModel.setClientVolume((clientShown + it * CLIENT_VOLUME_STEP).coerceIn(0f, 1f)) }
    )
}

@Composable
private fun VolumeSlider(
    icon: Painter,
    label: String,
    labelColor: Color,
    value: Float,
    onValueChange: (Float) -> Unit,
    onStep: (Int) -> Unit,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null
) {
    Text(label, color = labelColor, fontSize = 13.sp, lineHeight = 16.sp, modifier = Modifier.padding(start = 36.dp).clearAndSetSemantics {})
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null)
        Slider(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            onValueChangeFinished = onValueChangeFinished,
            // a fixed grey can vanish on the colour of a cover
            colors = SliderDefaults.colors(inactiveTrackColor = LocalContentColor.current.copy(alpha = 0.26f)),
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
                .semantics { contentDescription = label }
                .dpadFocus()
                .dpadAdjust(onLeft = { onStep(-1) }, onRight = { onStep(1) })
        )
        Text(
            text = stringResource(R.string.volume_value, (value * 100).roundToInt()),
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 40.dp)
        )
    }
}

private val MIN_COVER = 120.dp

// the five buttons and the space around them
private val CONTROLS_WIDTH = 380.dp

// sender has 16 volume steps above mute
private const val CLIENT_VOLUME_STEP = 1f / 16
