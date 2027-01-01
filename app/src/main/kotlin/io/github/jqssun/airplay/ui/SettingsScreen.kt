package io.github.jqssun.airplay.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.jqssun.airplay.BuildConfig
import io.github.jqssun.airplay.Prefs
import io.github.jqssun.airplay.R
import io.github.jqssun.airplay.Updates
import io.github.jqssun.airplay.appSettingsIntent
import io.github.jqssun.airplay.canAutoLaunch
import io.github.jqssun.airplay.openOverlaySettings
import io.github.jqssun.airplay.deviceName
import io.github.jqssun.airplay.hasUpdateCheck
import io.github.jqssun.airplay.openLink
import io.github.jqssun.airplay.viewmodel.MainViewModel
import io.github.jqssun.airplay.viewmodel.UpdateCheck
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import kotlin.math.roundToInt

private const val VIDEO_AV_OFFSET_STEP_MS = 10

@Composable
fun SettingsScreen(viewModel: MainViewModel, onLogs: () -> Unit, onBack: () -> Unit) {
    val serverName by viewModel.pref(Prefs.SERVER_NAME).collectAsState()
    val h265 by viewModel.pref(Prefs.H265).collectAsState()
    val enforceSdr by viewModel.pref(Prefs.ENFORCE_SDR).collectAsState()
    val alacEnabled by viewModel.pref(Prefs.ALAC_ENABLED).collectAsState()
    val aacEnabled by viewModel.pref(Prefs.AAC_ENABLED).collectAsState()
    val resolution by viewModel.pref(Prefs.RESOLUTION).collectAsState()
    val idlePreview by viewModel.pref(Prefs.IDLE_PREVIEW).collectAsState()
    val autoFullscreen by viewModel.pref(Prefs.AUTO_FULLSCREEN).collectAsState()
    val coverSide by viewModel.pref(Prefs.COVER_SIDE).collectAsState()
    val blendCover by viewModel.pref(Prefs.BLEND_COVER).collectAsState()
    val keepScreenOn by viewModel.pref(Prefs.KEEP_SCREEN_ON).collectAsState()
    val advertiseVideo by viewModel.pref(Prefs.ADVERTISE_VIDEO).collectAsState()
    val advertiseMirroring by viewModel.pref(Prefs.ADVERTISE_MIRRORING).collectAsState()
    val advertiseAudio by viewModel.pref(Prefs.ADVERTISE_AUDIO).collectAsState()
    val launchOnConnect by viewModel.pref(Prefs.LAUNCH_ON_CONNECT).collectAsState()
    val afterSession by viewModel.pref(Prefs.AFTER_SESSION).collectAsState()
    val maxFps by viewModel.pref(Prefs.MAX_FPS).collectAsState()
    val overscanned by viewModel.pref(Prefs.OVERSCANNED).collectAsState()
    val theme by viewModel.pref(Prefs.THEME).collectAsState()
    val accent by viewModel.pref(Prefs.ACCENT).collectAsState()
    val appIcon by viewModel.pref(Prefs.APP_ICON).collectAsState()
    val appIconMinimal by viewModel.pref(Prefs.APP_ICON_MINIMAL).collectAsState()
    val requirePin by viewModel.pref(Prefs.REQUIRE_PIN).collectAsState()
    val pinEachTime by viewModel.pref(Prefs.PIN_EACH_TIME).collectAsState()
    val allowNewConn by viewModel.pref(Prefs.ALLOW_NEW_CONN).collectAsState()
    val usbOnly by viewModel.pref(Prefs.USB_ONLY).collectAsState()
    val ownMdns by viewModel.pref(Prefs.OWN_MDNS).collectAsState()
    val autoStart by viewModel.pref(Prefs.AUTO_START).collectAsState()
    val bootAutoStart by viewModel.pref(Prefs.BOOT_AUTO_START).collectAsState()
    val runInBackground by viewModel.pref(Prefs.RUN_IN_BACKGROUND).collectAsState()
    val pauseOtherAudio by viewModel.pref(Prefs.PAUSE_OTHER_AUDIO).collectAsState()
    val serverPort by viewModel.pref(Prefs.SERVER_PORT).collectAsState()
    val audioLatencyMs by viewModel.pref(Prefs.AUDIO_LATENCY_MS).collectAsState()
    val videoAvOffsetMs by viewModel.pref(Prefs.VIDEO_AV_OFFSET_MS).collectAsState()
    val forceSwAlac by viewModel.pref(Prefs.FORCE_SW_ALAC).collectAsState()
    val forceSwAac by viewModel.pref(Prefs.FORCE_SW_AAC).collectAsState()
    val syncClientVolume by viewModel.pref(Prefs.SYNC_CLIENT_VOLUME).collectAsState()
    val remoteKeysToSender by viewModel.pref(Prefs.REMOTE_KEYS_TO_SENDER).collectAsState()
    val debugEnabled by viewModel.pref(Prefs.DEBUG_ENABLED).collectAsState()
    val developerOptions by viewModel.pref(Prefs.DEVELOPER_OPTIONS).collectAsState()
    val keyAllowFrameDrop by viewModel.pref(Prefs.KEY_ALLOW_FRAME_DROP).collectAsState()
    val realtimeDecoderPriority by viewModel.pref(Prefs.KEY_PRIORITY).collectAsState()
    val lowLatency by viewModel.pref(Prefs.LOW_LATENCY).collectAsState()
    val operatingRate by viewModel.pref(Prefs.OPERATING_RATE).collectAsState()
    val scheduledOutputBufferRelease by viewModel.pref(Prefs.SCHEDULED_OUTPUT_BUFFER_RELEASE).collectAsState()
    val benchmarkLog by viewModel.pref(Prefs.BENCHMARK_LOG).collectAsState()
    val audioAutoBuffer by viewModel.pref(Prefs.AUDIO_AUTO_BUFFER).collectAsState()
    val audioSync by viewModel.pref(Prefs.AUDIO_SYNC).collectAsState()
    val audioSyncOffsetMs by viewModel.pref(Prefs.AUDIO_SYNC_OFFSET_MS).collectAsState()
    val audioCushionMs by viewModel.pref(Prefs.AUDIO_CUSHION_MS).collectAsState()
    val audioAdaptiveStep by viewModel.pref(Prefs.AUDIO_ADAPTIVE_STEP).collectAsState()
    val oboeBufferFrames by viewModel.pref(Prefs.OBOE_BUFFER_FRAMES).collectAsState()
    val usageStats by viewModel.pref(Prefs.USAGE_STATS).collectAsState()
    val crashReports by viewModel.pref(Prefs.CRASH_REPORTS).collectAsState()
    val tri = listOf(
        Prefs.AUTO to stringResource(R.string.chip_auto),
        Prefs.ON to stringResource(R.string.chip_on),
        Prefs.OFF to stringResource(R.string.chip_off),
    )

    SettingsLayout(onBack) { group ->
        group(R.string.section_server) {
            val deviceName = LocalContext.current.deviceName()
            SettingTextField(
                label = stringResource(R.string.setting_server_name),
                value = serverName,
                onCommit = { viewModel.set(Prefs.SERVER_NAME, it) },
                description = stringResource(R.string.setting_server_name_desc),
                placeholder = deviceName
            )
            NameOnSender(serverName.ifBlank { deviceName })

            SettingTextField(
                label = stringResource(R.string.setting_server_port),
                value = serverPort.toString(),
                onCommit = { viewModel.set(Prefs.SERVER_PORT, it.toInt()) },
                description = stringResource(R.string.setting_server_port_desc),
                range = Prefs.SERVER_PORT.range
            )

            SettingSwitch(
                title = stringResource(R.string.setting_boot_auto_start),
                description = stringResource(R.string.setting_boot_auto_start_desc),
                checked = bootAutoStart,
                onCheckedChange = { viewModel.set(Prefs.BOOT_AUTO_START, it) },
                off = Effect(stringResource(R.string.boot_off), homeTiles(ready = false, afterStart = true)),
                on = Effect(stringResource(R.string.boot_on), homeTiles(ready = true, afterStart = true))
            )

            SettingSwitch(
                title = stringResource(R.string.setting_run_in_background),
                description = stringResource(R.string.setting_run_in_background_desc),
                checked = runInBackground,
                onCheckedChange = { viewModel.set(Prefs.RUN_IN_BACKGROUND, it) },
                off = Effect(stringResource(R.string.background_off), otherApp(ready = false)),
                on = Effect(stringResource(R.string.background_on), otherApp(ready = true))
            )

            SettingSwitch(
                title = stringResource(R.string.setting_pause_other_audio),
                description = stringResource(R.string.setting_pause_other_audio_desc),
                checked = pauseOtherAudio,
                onCheckedChange = { viewModel.set(Prefs.PAUSE_OTHER_AUDIO, it) },
                off = Effect(stringResource(R.string.pause_other_off), twoPlayers(otherPauses = false)),
                on = Effect(stringResource(R.string.pause_other_on), twoPlayers(otherPauses = true))
            )

            UpdateSettings(viewModel)
        }
        group(R.string.section_connection) {
            SettingPictures(
                title = stringResource(R.string.setting_discovery),
                description = stringResource(if (usbOnly) R.string.setting_discovery_usb_desc else R.string.setting_discovery_all_desc),
                value = usbOnly,
                options = listOf(
                    Choice(false, stringResource(R.string.chip_all_networks), networks(all = true)),
                    Choice(true, stringResource(R.string.chip_usb_only), networks(all = false)),
                ),
                onValueChange = { viewModel.set(Prefs.USB_ONLY, it) }
            )

            if (!usbOnly) {
                SettingSwitch(
                    title = stringResource(R.string.setting_own_mdns),
                    description = stringResource(R.string.setting_own_mdns_desc),
                    checked = ownMdns,
                    onCheckedChange = { viewModel.set(Prefs.OWN_MDNS, it) },
                    off = Effect(stringResource(R.string.own_mdns_off)),
                    on = Effect(stringResource(R.string.own_mdns_on))
                )
            }

            SettingSwitch(
                title = stringResource(R.string.setting_require_pin),
                description = stringResource(R.string.setting_require_pin_desc),
                checked = requirePin,
                onCheckedChange = { viewModel.set(Prefs.REQUIRE_PIN, it) },
                off = Effect(stringResource(R.string.pin_off), sentPicture),
                on = Effect(stringResource(R.string.pin_on), pinCode)
            )

            if (requirePin) {
                SettingSwitch(
                    title = stringResource(R.string.setting_pin_each_time),
                    description = stringResource(R.string.setting_pin_each_time_desc),
                    checked = pinEachTime,
                    onCheckedChange = { viewModel.set(Prefs.PIN_EACH_TIME, it) },
                    off = Effect(stringResource(R.string.pin_each_time_off)),
                    on = Effect(stringResource(R.string.pin_each_time_on))
                )

                val senders by viewModel.pairedSenders.collectAsState()
                val connections by viewModel.connectionCount.collectAsState()
                val shownPin by viewModel.pinCode.collectAsState()
                // a sender that pairs now changes these two
                LaunchedEffect(connections, shownPin) { viewModel.countPairedSenders() }
                // not disabled at 0: the remote would lose the focus after the press
                ListItem(
                    modifier = Modifier.dpadFocus(RectangleShape).clickable(role = Role.Button, onClick = viewModel::forgetPairedSenders),
                    headlineContent = { Text(stringResource(R.string.setting_forget_senders, senders)) },
                    supportingContent = { Text(stringResource(R.string.setting_forget_senders_desc)) },
                    trailingContent = { Icon(Icons.Default.Delete, contentDescription = null) }
                )
            }

            SettingSwitch(
                title = stringResource(R.string.setting_allow_new_conn),
                description = stringResource(R.string.setting_allow_new_conn_desc),
                checked = allowNewConn,
                onCheckedChange = { viewModel.set(Prefs.ALLOW_NEW_CONN, it) },
                off = Effect(stringResource(R.string.new_conn_off), twoSenders(secondPlays = false)),
                on = Effect(stringResource(R.string.new_conn_on), twoSenders(secondPlays = true))
            )

            val ctx = LocalContext.current
            val hasOverlayPermission = rememberCanAutoLaunch()
            val needsOverlayPermission = launchOnConnect && !hasOverlayPermission
            val autoLaunch = launchOnConnect && hasOverlayPermission
            ListItem(
                modifier = Modifier
                    .dpadFocus(RectangleShape)
                    .toggleable(
                        value = autoLaunch,
                        role = Role.Switch,
                        onValueChange = {
                            viewModel.set(Prefs.LAUNCH_ON_CONNECT, it)
                            if (it && !ctx.canAutoLaunch() && !ctx.openOverlaySettings()) ctx.startActivity(ctx.appSettingsIntent())
                        }
                    ),
                headlineContent = { Text(stringResource(R.string.setting_launch_on_connect)) },
                supportingContent = {
                    Column {
                        Text(stringResource(
                            if (needsOverlayPermission) R.string.setting_launch_on_connect_no_permission
                            else R.string.setting_launch_on_connect_desc
                        ))
                        OffAndOn(
                            autoLaunch,
                            off = Effect(stringResource(R.string.launch_off), homeTiles()),
                            on = Effect(stringResource(R.string.launch_on), sentPicture)
                        )
                    }
                },
                trailingContent = {
                    Switch(checked = autoLaunch, onCheckedChange = null)
                }
            )

            SettingPictures(
                title = stringResource(R.string.setting_after_session),
                description = stringResource(R.string.setting_after_session_desc),
                value = afterSession,
                options = listOf(
                    Choice(Prefs.PREVIOUS, stringResource(R.string.chip_previous_screen), otherApp()),
                    Choice(Prefs.HOME, stringResource(R.string.chip_home_screen), homeTiles()),
                    Choice(Prefs.STAY, stringResource(R.string.chip_stay), receiverScreen),
                ),
                onValueChange = { viewModel.set(Prefs.AFTER_SESSION, it) }
            )
        }
        group(R.string.section_display) {
            SettingSwitch(
                title = stringResource(R.string.setting_auto_fullscreen),
                description = stringResource(R.string.setting_auto_fullscreen_desc),
                checked = autoFullscreen,
                onCheckedChange = { viewModel.set(Prefs.AUTO_FULLSCREEN, it) },
                off = Effect(stringResource(R.string.fullscreen_off), pictureInApp),
                on = Effect(stringResource(R.string.fullscreen_on), sentPicture)
            )

            if (isTv()) {
                SettingPictures(
                    title = stringResource(R.string.setting_cover_side),
                    description = stringResource(R.string.setting_cover_side_desc),
                    value = coverSide,
                    options = listOf(
                        // never blended: the clear edge shows which side is the cover
                        Choice(Prefs.LEFT, stringResource(R.string.chip_left), music(blend = false)),
                        Choice(Prefs.RIGHT, stringResource(R.string.chip_right), music(blend = false, coverRight = true)),
                        Choice(Prefs.SWAP, stringResource(R.string.chip_swap), music(blend = false, swaps = true)),
                    ),
                    onValueChange = { viewModel.set(Prefs.COVER_SIDE, it) }
                )
            }

            SettingPictures(
                title = stringResource(R.string.setting_blend_cover),
                description = stringResource(R.string.setting_blend_cover_desc),
                value = blendCover,
                options = listOf(
                    Choice(true, stringResource(R.string.chip_blended), music(blend = true)),
                    Choice(false, stringResource(R.string.chip_separate), music(blend = false)),
                ),
                onValueChange = { viewModel.set(Prefs.BLEND_COVER, it) }
            )

            SettingResolution(
                value = resolution,
                onValueChange = { viewModel.set(Prefs.RESOLUTION, it) }
            )

            SettingChipField(
                title = stringResource(R.string.setting_max_fps),
                description = stringResource(R.string.setting_max_fps_desc),
                value = maxFps.toString(),
                presets = listOf("24" to "24", "30" to "30", "60" to "60", "120" to "120"),
                placeholder = stringResource(R.string.setting_max_fps_placeholder),
                keyboardType = KeyboardType.Number,
                picture = motion(maxFps),
                onValueChange = { it.toIntOrNull()?.let { v -> viewModel.set(Prefs.MAX_FPS, v) } }
            )

            SettingSwitch(
                title = stringResource(R.string.setting_overscanned),
                description = stringResource(R.string.setting_overscanned_desc),
                checked = overscanned,
                onCheckedChange = { viewModel.set(Prefs.OVERSCANNED, it) },
                off = Effect(stringResource(R.string.overscanned_off), overscan(border = false)),
                on = Effect(stringResource(R.string.overscanned_on), overscan(border = true))
            )

            val maxOffset = Prefs.VIDEO_AV_OFFSET_MS.range.last
            var offsetVal by remember(videoAvOffsetMs) { mutableFloatStateOf(videoAvOffsetMs.toFloat()) }
            fun stepOffset(by: Int) = viewModel.set(Prefs.VIDEO_AV_OFFSET_MS, (videoAvOffsetMs + by).coerceIn(0, maxOffset))
            ListItem(
                headlineContent = { Text(stringResource(R.string.setting_video_av_offset)) },
                supportingContent = {
                    Column {
                        Text(stringResource(R.string.setting_video_av_offset_desc))
                        Slider(
                            value = offsetVal,
                            onValueChange = { offsetVal = it },
                            onValueChangeFinished = { viewModel.set(Prefs.VIDEO_AV_OFFSET_MS, offsetVal.roundToInt()) },
                            valueRange = 0f..maxOffset.toFloat(),
                            steps = maxOffset / VIDEO_AV_OFFSET_STEP_MS - 1,
                            modifier = Modifier.dpadFocus().dpadAdjust(
                                onLeft = { stepOffset(-VIDEO_AV_OFFSET_STEP_MS) },
                                onRight = { stepOffset(VIDEO_AV_OFFSET_STEP_MS) }
                            )
                        )
                    }
                },
                trailingContent = { Text(stringResource(R.string.audio_delay_value, offsetVal.roundToInt())) }
            )

            SettingPictures(
                title = stringResource(R.string.setting_theme),
                description = stringResource(R.string.setting_theme_desc),
                value = theme,
                options = listOf(
                    Prefs.AUTO to R.string.chip_system,
                    Prefs.LIGHT to R.string.chip_light,
                    Prefs.DARK to R.string.chip_dark,
                    Prefs.BLACK to R.string.chip_black,
                ).map { (key, label) -> Choice(key, stringResource(label), theme(key, accent)) },
                onValueChange = { viewModel.set(Prefs.THEME, it) }
            )

            SettingAccent(value = accent, onValueChange = { viewModel.set(Prefs.ACCENT, it) })

            val tv = isTv()
            SettingPictures(
                title = stringResource(R.string.setting_app_icon),
                description = stringResource(R.string.setting_app_icon_desc),
                value = appIcon,
                options = listOf(
                    Prefs.PLAY to R.string.chip_icon_play,
                    Prefs.SUN to R.string.chip_icon_sun,
                    Prefs.LIGHT to R.string.chip_light,
                    Prefs.DARK to R.string.chip_dark,
                ).map { (key, label) -> Choice(key, stringResource(label), if (tv) launcherBanner(key, appIconMinimal) else launcherIcon(key)) },
                onValueChange = { viewModel.set(Prefs.APP_ICON, it) }
            )

            if (tv) {
                SettingSwitch(
                    title = stringResource(R.string.setting_app_icon_minimal),
                    description = stringResource(R.string.setting_app_icon_minimal_desc),
                    checked = appIconMinimal,
                    onCheckedChange = { viewModel.set(Prefs.APP_ICON_MINIMAL, it) },
                    off = Effect(stringResource(R.string.app_icon_minimal_off), launcherBanner(appIcon, minimal = false)),
                    on = Effect(stringResource(R.string.app_icon_minimal_on), launcherBanner(appIcon, minimal = true))
                )
            }
        }
        group(R.string.section_decode) {
            SettingChips(
                title = stringResource(R.string.setting_h265),
                description = stringResource(R.string.setting_h265_desc),
                value = h265,
                options = tri,
                onValueChange = { viewModel.set(Prefs.H265, it) }
            )

            SettingSwitch(
                title = stringResource(R.string.setting_sw_alac),
                description = stringResource(R.string.setting_sw_alac_desc),
                checked = forceSwAlac,
                onCheckedChange = { viewModel.set(Prefs.FORCE_SW_ALAC, it) },
                off = Effect(stringResource(R.string.sw_decoder_off)),
                on = Effect(stringResource(R.string.sw_decoder_on))
            )

            SettingSwitch(
                title = stringResource(R.string.setting_sw_aac),
                description = stringResource(R.string.setting_sw_aac_desc),
                checked = forceSwAac,
                onCheckedChange = { viewModel.set(Prefs.FORCE_SW_AAC, it) },
                off = Effect(stringResource(R.string.sw_decoder_off)),
                on = Effect(stringResource(R.string.sw_decoder_on))
            )

            SettingSwitch(
                title = stringResource(R.string.setting_sync_client_volume),
                description = stringResource(R.string.setting_sync_client_volume_desc),
                checked = syncClientVolume,
                onCheckedChange = { viewModel.set(Prefs.SYNC_CLIENT_VOLUME, it) },
                off = Effect(stringResource(R.string.sync_volume_off), volumes(together = false)),
                on = Effect(stringResource(R.string.sync_volume_on), volumes(together = true))
            )

            SettingSwitch(
                title = stringResource(R.string.setting_remote_keys_to_sender),
                description = stringResource(R.string.setting_remote_keys_to_sender_desc),
                checked = remoteKeysToSender,
                onCheckedChange = { viewModel.set(Prefs.REMOTE_KEYS_TO_SENDER, it) },
                off = Effect(stringResource(R.string.remote_keys_off), remoteKeys(reachSender = false)),
                on = Effect(stringResource(R.string.remote_keys_on), remoteKeys(reachSender = true))
            )
        }
        group(R.string.section_developer) {
            ListItem(
                modifier = Modifier.dpadFocus(RectangleShape).clickable(role = Role.Button, onClick = onLogs),
                headlineContent = { Text(stringResource(R.string.tab_logs)) },
                supportingContent = { Text(stringResource(R.string.setting_logs_desc)) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) }
            )

            SettingSwitch(
                title = stringResource(R.string.setting_developer_options),
                description = stringResource(R.string.setting_developer_options_desc),
                checked = developerOptions,
                onCheckedChange = { viewModel.set(Prefs.DEVELOPER_OPTIONS, it) }
            )

            if (developerOptions) {
                SettingSwitch(
                    title = stringResource(R.string.setting_auto_start),
                    description = stringResource(R.string.setting_auto_start_desc),
                    checked = autoStart,
                    onCheckedChange = { viewModel.set(Prefs.AUTO_START, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_keep_screen_on),
                    description = stringResource(R.string.setting_keep_screen_on_desc),
                    checked = keepScreenOn,
                    onCheckedChange = { viewModel.set(Prefs.KEEP_SCREEN_ON, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_idle_preview),
                    description = stringResource(R.string.setting_idle_preview_desc),
                    checked = idlePreview,
                    onCheckedChange = { viewModel.set(Prefs.IDLE_PREVIEW, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_advertise_video),
                    description = stringResource(R.string.setting_advertise_video_desc),
                    checked = advertiseVideo,
                    onCheckedChange = { viewModel.set(Prefs.ADVERTISE_VIDEO, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_advertise_mirroring),
                    description = stringResource(R.string.setting_advertise_mirroring_desc),
                    checked = advertiseMirroring,
                    onCheckedChange = { viewModel.set(Prefs.ADVERTISE_MIRRORING, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_advertise_audio),
                    description = stringResource(R.string.setting_advertise_audio_desc),
                    checked = advertiseAudio,
                    onCheckedChange = { viewModel.set(Prefs.ADVERTISE_AUDIO, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_alac),
                    description = stringResource(R.string.setting_alac_desc),
                    checked = alacEnabled,
                    onCheckedChange = { viewModel.set(Prefs.ALAC_ENABLED, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_aac),
                    description = stringResource(R.string.setting_aac_desc),
                    checked = aacEnabled,
                    onCheckedChange = { viewModel.set(Prefs.AAC_ENABLED, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_key_allow_frame_drop),
                    description = stringResource(R.string.setting_key_allow_frame_drop_desc),
                    checked = keyAllowFrameDrop,
                    onCheckedChange = { viewModel.set(Prefs.KEY_ALLOW_FRAME_DROP, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_enforce_sdr),
                    description = stringResource(R.string.setting_enforce_sdr_desc),
                    checked = enforceSdr,
                    onCheckedChange = { viewModel.set(Prefs.ENFORCE_SDR, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_realtime_decoder_priority),
                    description = stringResource(R.string.setting_realtime_decoder_priority_desc),
                    checked = realtimeDecoderPriority,
                    onCheckedChange = { viewModel.set(Prefs.KEY_PRIORITY, it) }
                )

                SettingChips(
                    title = stringResource(R.string.setting_operating_rate),
                    description = stringResource(R.string.setting_operating_rate_desc),
                    value = operatingRate,
                    options = tri,
                    onValueChange = { viewModel.set(Prefs.OPERATING_RATE, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_low_latency),
                    description = stringResource(R.string.setting_low_latency_desc),
                    checked = lowLatency,
                    onCheckedChange = { viewModel.set(Prefs.LOW_LATENCY, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_scheduled_output_buffer_release),
                    description = stringResource(R.string.setting_scheduled_output_buffer_release_desc),
                    checked = scheduledOutputBufferRelease,
                    onCheckedChange = { viewModel.set(Prefs.SCHEDULED_OUTPUT_BUFFER_RELEASE, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_audio_delay),
                    description = stringResource(R.string.setting_audio_delay_desc),
                    checked = audioLatencyMs >= 0,
                    onCheckedChange = { viewModel.set(Prefs.AUDIO_LATENCY_MS, if (it) 250 else -1) }
                )

                if (audioLatencyMs >= 0) {
                    var sliderVal by remember(audioLatencyMs) { mutableFloatStateOf(audioLatencyMs.toFloat()) }
                    ListItem(
                        headlineContent = {
                            Slider(
                                value = sliderVal,
                                onValueChange = { sliderVal = it },
                                onValueChangeFinished = { viewModel.set(Prefs.AUDIO_LATENCY_MS, sliderVal.roundToInt()) },
                                valueRange = 0f..1000f,
                                steps = 19,
                                modifier = Modifier.dpadFocus().dpadAdjust(
                                    onLeft = { viewModel.set(Prefs.AUDIO_LATENCY_MS, (audioLatencyMs - 50).coerceIn(0, 1000)) },
                                    onRight = { viewModel.set(Prefs.AUDIO_LATENCY_MS, (audioLatencyMs + 50).coerceIn(0, 1000)) }
                                )
                            )
                        },
                        trailingContent = { Text(stringResource(R.string.audio_delay_value, sliderVal.roundToInt())) }
                    )
                }

                SettingSwitch(
                    title = stringResource(R.string.setting_audio_sync),
                    description = stringResource(R.string.setting_audio_sync_desc),
                    checked = audioSync,
                    onCheckedChange = { viewModel.set(Prefs.AUDIO_SYNC, it) }
                )

                if (audioSync) {
                    var offsetVal by remember(audioSyncOffsetMs) { mutableFloatStateOf(audioSyncOffsetMs.toFloat()) }
                    ListItem(
                        headlineContent = {
                            Slider(
                                value = offsetVal,
                                onValueChange = { offsetVal = it },
                                onValueChangeFinished = { viewModel.set(Prefs.AUDIO_SYNC_OFFSET_MS, offsetVal.roundToInt()) },
                                valueRange = 0f..1000f,
                                steps = 19,
                                modifier = Modifier.dpadFocus().dpadAdjust(
                                    onLeft = { viewModel.set(Prefs.AUDIO_SYNC_OFFSET_MS, (audioSyncOffsetMs - 50).coerceIn(0, 1000)) },
                                    onRight = { viewModel.set(Prefs.AUDIO_SYNC_OFFSET_MS, (audioSyncOffsetMs + 50).coerceIn(0, 1000)) }
                                )
                            )
                        },
                        trailingContent = { Text(stringResource(R.string.audio_delay_value, offsetVal.roundToInt())) }
                    )
                }

                SettingSwitch(
                    title = stringResource(R.string.setting_audio_auto_buffer),
                    description = stringResource(R.string.setting_audio_auto_buffer_desc),
                    checked = audioAutoBuffer,
                    onCheckedChange = { viewModel.set(Prefs.AUDIO_AUTO_BUFFER, it) }
                )

                if (audioAutoBuffer) {
                    val maxStep = Prefs.AUDIO_ADAPTIVE_STEP.range.last
                    var stepVal by remember(audioAdaptiveStep) { mutableFloatStateOf(audioAdaptiveStep.toFloat()) }
                    ListItem(
                        headlineContent = {
                            Slider(
                                value = stepVal,
                                onValueChange = { stepVal = it },
                                onValueChangeFinished = { viewModel.set(Prefs.AUDIO_ADAPTIVE_STEP, stepVal.roundToInt()) },
                                valueRange = 0f..maxStep.toFloat(),
                                steps = maxStep - 1,
                                modifier = Modifier.dpadFocus().dpadAdjust(
                                    onLeft = { viewModel.set(Prefs.AUDIO_ADAPTIVE_STEP, (audioAdaptiveStep - 1).coerceIn(0, maxStep)) },
                                    onRight = { viewModel.set(Prefs.AUDIO_ADAPTIVE_STEP, (audioAdaptiveStep + 1).coerceIn(0, maxStep)) }
                                )
                            )
                        },
                        trailingContent = {
                            val step = stepVal.roundToInt().coerceIn(0, maxStep)
                            Text(stringResource(R.string.audio_adaptive_value,
                                Prefs.ADAPTIVE_PERCENTILES[step],
                                stringArrayResource(R.array.audio_adaptive_step_names)[step]))
                        }
                    )
                } else {
                    SettingTextField(
                        label = stringResource(R.string.setting_audio_cushion_ms),
                        value = audioCushionMs.toString(),
                        onCommit = { viewModel.set(Prefs.AUDIO_CUSHION_MS, it.toInt()) },
                        description = stringResource(R.string.setting_audio_cushion_ms_desc),
                        range = Prefs.AUDIO_CUSHION_MS.range
                    )
                }

                SettingTextField(
                    label = stringResource(R.string.setting_oboe_buffer_frames),
                    value = oboeBufferFrames.toString(),
                    onCommit = { viewModel.set(Prefs.OBOE_BUFFER_FRAMES, it.toInt()) },
                    description = stringResource(R.string.setting_oboe_buffer_frames_desc),
                    range = Prefs.OBOE_BUFFER_FRAMES.range
                )


                SettingSwitch(
                    title = stringResource(R.string.setting_debug_overlay),
                    description = stringResource(R.string.setting_debug_overlay_desc),
                    checked = debugEnabled,
                    onCheckedChange = { viewModel.set(Prefs.DEBUG_ENABLED, it) }
                )

                SettingSwitch(
                    title = stringResource(R.string.setting_benchmark_log),
                    description = stringResource(R.string.setting_benchmark_log_desc),
                    checked = benchmarkLog,
                    onCheckedChange = { viewModel.set(Prefs.BENCHMARK_LOG, it) }
                )
            }
        }
        group(R.string.section_privacy) {
            SettingSwitch(
                title = stringResource(R.string.setting_usage_stats),
                description = stringResource(R.string.setting_usage_stats_desc),
                checked = usageStats,
                onCheckedChange = { viewModel.chooseTelemetry(usage = it, crashes = crashReports) }
            )

            SettingSwitch(
                title = stringResource(R.string.setting_crash_reports),
                description = stringResource(R.string.setting_crash_reports_desc),
                checked = crashReports,
                onCheckedChange = { viewModel.chooseTelemetry(usage = usageStats, crashes = it) }
            )

            Privacy()
        }
        group(R.string.section_report) { ReportBugs() }
        // Google Play does not allow links to other ways to pay
        if (!BuildConfig.PLAY) group(R.string.section_donate) { Donate() }
    }
}

/** Looks again when the user comes back from the system settings. */
@Composable
internal fun rememberCanAutoLaunch(): Boolean {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(ctx.canAutoLaunch()) }
    LifecycleResumeEffect(ctx) {
        allowed = ctx.canAutoLaunch()
        onPauseOrDispose { }
    }
    return allowed
}

private val GROUPS = listOfNotNull(
    R.string.section_server, R.string.section_connection, R.string.section_display, R.string.section_decode, R.string.section_developer, R.string.section_privacy, R.string.section_report,
    if (BuildConfig.PLAY) null else R.string.section_donate
)

/** On a wide screen the groups stand on the left and one of them shows. On a phone they follow each other. */
@Composable
private fun SettingsLayout(
    onBack: () -> Unit,
    settings: @Composable ColumnScope.(group: @Composable (Int, @Composable () -> Unit) -> Unit) -> Unit
) = BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
    if (maxWidth < 600.dp) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            ScreenTitle(stringResource(R.string.tab_settings), onBack, Modifier.padding(horizontal = edge()))
            settings { title, content ->
                SectionHeader(stringResource(title))
                content()
            }
        }
        return@BoxWithConstraints
    }
    var selected by rememberSaveable { mutableIntStateOf(GROUPS.first()) }
    var inRail by remember { mutableStateOf(false) }
    val focus = remember { GROUPS.associateWith { FocusRequester() } }
    val tv = isTv()
    LaunchedEffect(Unit) { if (tv) focus.getValue(selected).requestFocusUntilLanded(attempts = 20) { inRail } }
    // with a remote, Back goes to the groups first; after a touch no group can take the focus
    BackHandler(enabled = tv && !inRail) { if (!focus.getValue(selected).requestFocus() && !inRail) onBack() }
    Row(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .width(280.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .verticalScroll(rememberScrollState())
                .padding(start = edge() - 20.dp, end = 12.dp, top = if (tv) 40.dp else 12.dp, bottom = 12.dp)
                .onFocusChanged { inRail = it.hasFocus }
                // Left from a setting must land on the open group, not on the one at the same height
                .focusProperties { onEnter = { focus.getValue(selected).requestFocus() } }
                .focusGroup()
        ) {
            ScreenTitle(stringResource(R.string.tab_settings), onBack, Modifier.padding(start = 20.dp, bottom = 12.dp))
            GROUPS.forEach { g ->
                Pill(
                    stringResource(g), { selected = g },
                    Modifier.fillMaxWidth().focusRequester(focus.getValue(g)).onFocusChanged { if (it.isFocused) selected = g },
                    selected = g == selected
                )
            }
        }
        key(selected) {
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = edge() - 16.dp, top = if (tv) 40.dp else 12.dp, bottom = if (tv) 40.dp else 12.dp)
            ) {
                settings { title, content -> if (title == selected) content() }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingResolution(
    value: String,
    onValueChange: (String) -> Unit
) {
    val presets = listOf(
        Prefs.AUTO to stringResource(R.string.chip_auto),
        "1280x720" to "1280x720",
        "1920x1080" to "1920x1080",
        "3840x2160" to "3840x2160"
    )
    val devicePresets = listOf(
        Prefs.PORTRAIT to stringResource(R.string.chip_device_portrait),
        Prefs.LANDSCAPE to stringResource(R.string.chip_device_landscape)
    )
    val isPreset = (presets + devicePresets).any { it.first == value }
    var editing by remember { mutableStateOf(false) }
    val parts = if (!isPreset && value.contains("x")) value.split("x", limit = 2) else listOf("", "")
    var width by remember(value) { mutableStateOf(if (isPreset) "" else parts[0]) }
    var height by remember(value) { mutableStateOf(if (isPreset) "" else parts.getOrElse(1) { "" }) }

    ListItem(
        headlineContent = { Text(stringResource(R.string.setting_resolution)) },
        supportingContent = {
            Column {
                Text(stringResource(R.string.setting_resolution_desc))
                Spacer(Modifier.height(8.dp))
                MiniScreen(picture = pictureShape(value))
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    @Composable
                    fun presetChip(key: String, label: String) = SettingChip(
                        selected = value == key && !editing,
                        onClick = {
                            editing = false
                            width = ""; height = ""
                            onValueChange(key)
                        },
                        label = { Text(label) },
                        modifier = Modifier.dpadFocus(CircleShape)
                    )
                    presets.forEach { (key, label) -> presetChip(key, label) }
                    SettingChip(
                        selected = !isPreset || editing,
                        onClick = { editing = true },
                        label = { Text(stringResource(R.string.chip_custom)) },
                        modifier = Modifier.dpadFocus(CircleShape)
                    )
                    devicePresets.forEach { (key, label) -> presetChip(key, label) }
                }
                if (editing || !isPreset) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = width,
                            onValueChange = { width = it.filter { c -> c.isDigit() }.take(5) },
                            singleLine = true,
                            label = { Text(stringResource(R.string.setting_resolution_width)) },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Next
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = height,
                            onValueChange = { height = it.filter { c -> c.isDigit() }.take(5) },
                            singleLine = true,
                            label = { Text(stringResource(R.string.setting_resolution_height)) },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = doneAndHide {
                                val w = width.toIntOrNull()
                                val h = height.toIntOrNull()
                                if (w != null && w > 0 && h != null && h > 0) {
                                    onValueChange("${w}x${h}")
                                    editing = false
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    )
}

private val ACCENTS = listOf(
    Prefs.ACCENT.def to R.string.color_teal,
    "#2979FF" to R.string.color_blue,
    "#7C4DFF" to R.string.color_violet,
    "#E91E63" to R.string.color_pink,
    "#E53935" to R.string.color_red,
    "#FB8C00" to R.string.color_orange,
    "#43A047" to R.string.color_green,
    "#8A8A8A" to R.string.color_grey,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingAccent(value: String, onValueChange: (String) -> Unit) {
    val isPreset = ACCENTS.any { it.first == value }
    var editing by remember { mutableStateOf(false) }
    var text by remember(value) { mutableStateOf(value.drop(1)) }
    ListItem(
        headlineContent = { Text(stringResource(R.string.setting_accent)) },
        supportingContent = {
            Column {
                Text(stringResource(R.string.setting_accent_desc))
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    ACCENTS.forEach { (hex, name) ->
                        Swatch(Color(hex.toColorInt()), stringResource(name), selected = value == hex && !editing) {
                            editing = false
                            onValueChange(hex)
                        }
                    }
                    SettingChip(
                        selected = !isPreset || editing,
                        onClick = { editing = true },
                        label = { Text(stringResource(R.string.chip_custom)) },
                        modifier = Modifier.dpadFocus(CircleShape)
                    )
                }
                if (editing || !isPreset) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = {
                            text = it.filter { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' }.take(6).uppercase()
                            if (text.length == 6) onValueChange("#$text")
                        },
                        prefix = { Text("#") },
                        singleLine = true,
                        isError = text.length != 6,
                        label = { Text(stringResource(R.string.setting_accent_hex)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                        keyboardActions = doneAndHide {},
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    )
}

@Composable
private fun Swatch(color: Color, name: String, selected: Boolean, onClick: () -> Unit) = Box(
    Modifier
        .size(48.dp)
        .dpadFocus(CircleShape)
        .clip(CircleShape)
        .selectable(selected, role = Role.RadioButton, onClick = onClick)
        .semantics { contentDescription = name }
        .padding(6.dp)
        .background(color, CircleShape),
    contentAlignment = Alignment.Center
) {
    if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = if (color.luminance() > 0.4f) Color.Black else Color.White)
}

@Composable
private fun doneAndHide(commit: () -> Unit): KeyboardActions {
    val keyboard = LocalSoftwareKeyboardController.current
    return KeyboardActions(onDone = { commit(); keyboard?.hide() })
}

@Composable
private fun SettingTextField(
    label: String,
    value: String,
    onCommit: (String) -> Unit,
    description: String? = null,
    range: IntRange? = null,
    placeholder: String? = null
) {
    var text by remember(value) { mutableStateOf(value) }
    val valid = range == null || text.toIntOrNull()?.let { it in range } == true
    fun save() {
        if (valid && text != value) onCommit(text)
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = if (range == null) it else it.filter { c -> c.isDigit() }.take(6) },
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        supportingText = description?.let { { Text(it) } },
        singleLine = true,
        isError = !valid,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (range == null) KeyboardType.Text else KeyboardType.Number,
            imeAction = ImeAction.Done
        ),
        keyboardActions = doneAndHide(::save),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 8.dp)
            .onFocusChanged { if (!it.isFocused) save() }
    )
}

@Composable
private fun SettingChipField(
    title: String,
    description: String,
    value: String,
    presets: List<Pair<String, String>>,
    placeholder: String,
    picture: Picture,
    keyboardType: KeyboardType = KeyboardType.Text,
    onValueChange: (String) -> Unit
) {
    val isPreset = presets.any { it.first == value }
    var editing by remember { mutableStateOf(false) }
    var text by remember(value) { mutableStateOf(if (isPreset) "" else value) }

    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Column {
                Text(description)
                Spacer(Modifier.height(8.dp))
                MiniScreen(picture = picture)
                Spacer(Modifier.height(8.dp))
                ChipRow(if (editing) "" else value, presets, { editing = false; text = ""; onValueChange(it) }) {
                    SettingChip(
                        selected = !isPreset || editing,
                        onClick = { editing = true },
                        label = { Text(stringResource(R.string.chip_custom)) },
                        modifier = Modifier.dpadFocus(CircleShape)
                    )
                }
                if (editing || !isPreset) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        label = { Text(placeholder) },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = keyboardType,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = doneAndHide {
                            if (text.isNotBlank()) {
                                onValueChange(text)
                                editing = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(
    value: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
    trailing: @Composable () -> Unit = {}
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, label) ->
            SettingChip(
                selected = value == key,
                onClick = { onSelect(key) },
                label = { Text(label) },
                modifier = Modifier.dpadFocus(CircleShape)
            )
        }
        trailing()
    }
}

@Composable
private fun SettingChips(
    title: String,
    description: String,
    value: String,
    options: List<Pair<String, String>>,
    onValueChange: (String) -> Unit
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Column {
                Text(description)
                Spacer(Modifier.height(8.dp))
                ChipRow(value, options, onValueChange)
            }
        }
    )
}

@Composable
private fun UpdateSettings(viewModel: MainViewModel) {
    val ctx = LocalContext.current
    if (BuildConfig.PLAY || !remember(ctx) { ctx.hasUpdateCheck() }) return
    val check by viewModel.updateCheck.collectAsState()
    val newest by viewModel.pref(Prefs.UPDATE_VERSION).collectAsState()
    val notice by viewModel.pref(Prefs.UPDATE_NOTICE).collectAsState()
    val isNew = Updates.isNewer(newest)
    val result = when (check) {
        UpdateCheck.RUNNING -> R.string.update_running
        UpdateCheck.FAILED -> R.string.update_failed
        UpdateCheck.DONE -> if (isNew) null else R.string.update_none
        UpdateCheck.IDLE -> null
    }
    ListItem(
        modifier = Modifier.dpadFocus(RectangleShape).clickable(role = Role.Button) { viewModel.checkForUpdate() },
        headlineContent = { Text(stringResource(R.string.setting_update_check)) },
        supportingContent = {
            Column {
                Text(stringResource(R.string.setting_update_check_desc, BuildConfig.VERSION_NAME))
                if (result != null) Text(stringResource(result), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    )
    if (isNew) {
        val url = stringResource(R.string.releases_url)
        val tv = isTv()
        ListItem(
            // the remote must reach it, or the page does not scroll to the code
            modifier = Modifier.dpadFocus(RectangleShape).then(
                if (tv) Modifier.focusable() else Modifier.clickable(role = Role.Button) { ctx.openLink(url) }
            ),
            headlineContent = { Text(stringResource(R.string.update_available, newest)) },
            supportingContent = {
                Column {
                    Text(url.removePrefix("https://"))
                    if (tv) Image(painterResource(R.drawable.qr_releases), stringResource(R.string.update_qr), Modifier.padding(top = 16.dp))
                }
            }
        )
    }
    SettingSwitch(
        title = stringResource(R.string.setting_update_notice),
        description = stringResource(R.string.setting_update_notice_desc),
        checked = notice,
        onCheckedChange = { viewModel.set(Prefs.UPDATE_NOTICE, it) }
    )
}

/** As in [Donate], a TV shows codes for a phone and a phone opens the links. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReportBugs() {
    val url = stringResource(R.string.report_url)
    val mail = stringResource(R.string.report_mail)
    val ctx = LocalContext.current
    val openGithub = { ctx.openLink(url) }
    val openMail = { ctx.openLink("mailto:$mail") }
    val tv = isTv()
    ListItem(
        headlineContent = { Text(stringResource(R.string.report_title)) },
        supportingContent = {
            Column {
                Text(stringResource(R.string.report_desc))
                if (tv) Text(stringResource(R.string.report_scan))
                Spacer(Modifier.height(16.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (tv) {
                        ReportCode(R.drawable.qr_mail, stringResource(R.string.report_qr_mail), stringResource(R.string.report_email))
                        ReportCode(R.drawable.qr_github, stringResource(R.string.report_qr_github), stringResource(R.string.report_github))
                    } else {
                        Button(openMail, Modifier.dpadFocus(CircleShape)) { Text(stringResource(R.string.report_email)) }
                        OutlinedButton(openGithub, Modifier.dpadFocus(CircleShape)) { Text(stringResource(R.string.report_github)) }
                    }
                }
            }
        }
    )
}

/** Google Play wants the policy in the app too. */
@Composable
private fun Privacy() {
    val url = stringResource(R.string.privacy_url)
    val ctx = LocalContext.current
    val tv = isTv()
    ListItem(
        modifier = Modifier.dpadFocus(RectangleShape).then(
            if (tv) Modifier.focusable() else Modifier.clickable(role = Role.Button) { ctx.openLink(url) }
        ),
        headlineContent = { Text(stringResource(R.string.privacy_title)) },
        supportingContent = {
            Column {
                Text(stringResource(R.string.privacy_desc) + " " + url.removePrefix("https://").substringBefore('#'))
                if (tv) Image(painterResource(R.drawable.qr_privacy), stringResource(R.string.privacy_qr), Modifier.padding(top = 16.dp))
            }
        }
    )
}

@Composable
private fun ReportCode(@DrawableRes code: Int, description: String, label: String) = Column(
    // the remote must reach it, or the page does not scroll
    Modifier.dpadFocus().focusable().padding(8.dp),
    horizontalAlignment = Alignment.CenterHorizontally
) {
    Image(painterResource(code), contentDescription = description)
    Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
}

/** A phone opens the link. A TV must not start a browser, so a phone scans the code. */
@Composable
private fun Donate() {
    // R8 then removes the texts and the pictures from the Google Play build
    if (BuildConfig.PLAY) return
    val url = stringResource(R.string.donate_url)
    val ctx = LocalContext.current
    val open = { ctx.openLink(url) }
    val tv = isTv()
    ListItem(
        modifier = if (tv) Modifier.dpadFocus(RectangleShape).focusable() else Modifier,
        headlineContent = { Text(stringResource(R.string.donate_title)) },
        supportingContent = {
            Column {
                Text(stringResource(R.string.donate_desc))
                if (tv) Text(stringResource(R.string.donate_scan))
                Spacer(Modifier.height(16.dp))
                if (tv) {
                    Image(painterResource(R.drawable.qr_donate), contentDescription = stringResource(R.string.donate_qr))
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.ic_kofi_cup), contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(url.removePrefix("https://"), style = MaterialTheme.typography.titleMedium)
                    }
                } else {
                    KofiButton(open)
                }
            }
        }
    )
}

/** The colours are those of Ko-fi, not of the theme. */
@Composable
private fun KofiButton(onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Button(
        onClick, Modifier.dpadFocus(shape), shape = shape,
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF5D76E), contentColor = Color(0xFF202020)),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Image(painterResource(R.drawable.ic_kofi_cup), contentDescription = null)
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.donate_button), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    off: Effect? = null,
    on: Effect? = null
) {
    ListItem(
        modifier = Modifier
            .dpadFocus(RectangleShape)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        headlineContent = { Text(title) },
        supportingContent = {
            Column {
                Text(description)
                if (off != null && on != null) OffAndOn(checked, off, on)
            }
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) }
    )
}

/** The selected chip is as strong as the focused button of the other screens. */
@Composable
private fun SettingChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier) = FilterChip(
    selected = selected, onClick = onClick, label = label, modifier = modifier, shape = CircleShape,
    colors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = MaterialTheme.colorScheme.onPrimary
    ),
    border = FilterChipDefaults.filterChipBorder(enabled = true, selected = selected, borderColor = MaterialTheme.colorScheme.outline)
)
