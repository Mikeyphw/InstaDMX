package com.goldrift.instadm.ui.settings

import android.os.Build
import io.github.mikeyphw.instadmx.integration.ForkSettingsPort
import com.goldrift.instadm.data.SettingsStore
import io.github.mikeyphw.instadmx.settings.rememberForkSettingsPresentation
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonSize
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.goldrift.instadm.R
import com.goldrift.instadm.data.AppSettings
import com.goldrift.instadm.data.BackgroundSyncMode
import io.github.mikeyphw.instadmx.sync.AdaptiveSyncSettings
import io.github.mikeyphw.instadmx.sync.AdaptiveSyncOptions
import com.goldrift.instadm.data.ThemeMode
import com.goldrift.instadm.ui.components.EmojiPickerDialog
import com.goldrift.instadm.ui.components.confirm
import com.goldrift.instadm.ui.components.segmentTick
import com.goldrift.instadm.ui.components.toggle
import com.goldrift.instadm.ui.theme.InstaDMTheme
import com.goldrift.instadm.ui.update.UpdateDialog
import io.github.mikeyphw.instadmx.updater.UpdateApk
import com.goldrift.instadm.update.UpdateInstaller
import com.goldrift.instadm.update.UpdateManifest
import com.goldrift.instadm.update.UpdateState
import kotlinx.coroutines.launch

/**
 * Device-local preferences for appearance, chat signals, notifications, and
 * the media cache. The theme selector is the screen's single expressive
 * accent; the remaining rows stay on quiet tonal containers.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onThemeModeChange: (ThemeMode) -> Unit,
    forkSettings: ForkSettingsPort,
    onDynamicColorChange: (Boolean) -> Unit,
    onDoubleTapEmojiChange: (String) -> Unit,
    onSendTypingChange: (Boolean) -> Unit,
    onSendReadReceiptsChange: (Boolean) -> Unit,
    onShowOnlineStatusChange: (Boolean) -> Unit = {},
    onShowNotificationPreviewsChange: (Boolean) -> Unit,
    onBackgroundSyncModeChange: (BackgroundSyncMode) -> Unit,
    onAdaptiveSyncChange: (AdaptiveSyncSettings) -> Unit,
    onVoiceBackgroundPlaybackChange: (Boolean) -> Unit,
    onNotesEnabledChange: (Boolean) -> Unit,
    onAutoCheckUpdatesChange: (Boolean) -> Unit,
    updateState: UpdateState,
    installedVersion: String,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: () -> Unit,
    onClearMediaCache: suspend () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val fork = rememberForkSettingsPresentation(forkSettings)
    var showEmojiPicker by remember { mutableStateOf(false) }
    var confirmClearCache by remember { mutableStateOf(false) }
    var clearingCache by remember { mutableStateOf(false) }
    var updateDialog by remember { mutableStateOf<Pair<UpdateManifest, UpdateApk>?>(null) }
    var canInstall by remember { mutableStateOf(UpdateInstaller.canInstall(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    // Granting install permission happens on a system page, so the dialog
    // re-reads it when the screen comes back instead of staying stale.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canInstall = UpdateInstaller.canInstall(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val dynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            MediumFlexibleTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.chat_back),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        val listTopShape = RoundedCornerShape(
            topStart = MaterialTheme.shapes.extraLarge.topStart,
            topEnd = MaterialTheme.shapes.extraLarge.topEnd,
            bottomEnd = CornerSize(0.dp),
            bottomStart = CornerSize(0.dp),
        )
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                ),
            shape = listTopShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            val navBarBottom = WindowInsets.navigationBars
                .asPaddingValues()
                .calculateBottomPadding()
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = navBarBottom + 24.dp,
                ),
            ) {
                item(key = "appearance") {
                    SettingsSectionHeader(R.string.settings_section_appearance)
                }
                item(key = "appearance-group") {
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        SegmentedListItem(
                            shapes = ListItemDefaults.segmentedShapes(index = 0, count = 2),
                            colors = settingsRowColors(),
                            content = {
                                Column {
                                    Text(
                                        text = stringResource(R.string.settings_theme),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    ThemeModeGroup(
                                        selected = settings.themeMode,
                                        onSelect = onThemeModeChange,
                                    )
                                }
                            },
                            supportingContent = {
                                Text(stringResource(R.string.settings_theme_supporting))
                            },
                        )
                        SettingSwitchRow(
                            checked = settings.dynamicColor && dynamicColorSupported,
                            onCheckedChange = onDynamicColorChange,
                            icon = Icons.Rounded.Palette,
                            label = stringResource(R.string.settings_dynamic_color),
                            supporting = if (dynamicColorSupported) {
                                stringResource(R.string.settings_dynamic_color_supporting)
                            } else {
                                stringResource(R.string.settings_dynamic_color_unavailable)
                            },
                            shapes = ListItemDefaults.segmentedShapes(index = 1, count = 2),
                            enabled = dynamicColorSupported,
                        )
                    }
                }

                fork.forkAppearanceItems(
                    scope = this,
                    installedVersion = installedVersion,
                )
                item(key = "privacy") {
                    SettingsSectionHeader(R.string.settings_section_privacy)
                }
                item(key = "privacy-group") {
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        SettingSwitchRow(
                            checked = settings.sendTypingIndicators,
                            onCheckedChange = onSendTypingChange,
                            icon = Icons.Rounded.Keyboard,
                            label = stringResource(R.string.settings_send_typing),
                            supporting = stringResource(R.string.settings_send_typing_supporting),
                            shapes = ListItemDefaults.segmentedShapes(index = 0, count = 3),
                        )
                        SettingSwitchRow(
                            checked = settings.sendReadReceipts,
                            onCheckedChange = onSendReadReceiptsChange,
                            icon = Icons.Rounded.DoneAll,
                            label = stringResource(R.string.settings_send_read_receipts),
                            supporting = stringResource(
                                R.string.settings_send_read_receipts_supporting,
                            ),
                            shapes = ListItemDefaults.segmentedShapes(index = 1, count = 3),
                        )
                        SettingSwitchRow(
                            checked = settings.showOnlineStatus,
                            onCheckedChange = onShowOnlineStatusChange,
                            icon = Icons.Rounded.Visibility,
                            label = stringResource(R.string.settings_show_online_status),
                            supporting = stringResource(
                                R.string.settings_show_online_status_supporting,
                            ),
                            shapes = ListItemDefaults.segmentedShapes(index = 2, count = 3),
                        )
                    }
                }

                item(key = "chats") {
                    SettingsSectionHeader(R.string.settings_section_chats)
                }
                item(key = "chats-group") {
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        SettingActionRow(
                            onClick = { showEmojiPicker = true },
                            icon = Icons.Rounded.EmojiEmotions,
                            label = stringResource(R.string.settings_double_tap_emoji),
                            supporting = stringResource(
                                R.string.settings_double_tap_emoji_supporting,
                                settings.doubleTapEmoji,
                            ),
                            shapes = ListItemDefaults.segmentedShapes(index = 0, count = 2),
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = settings.doubleTapEmoji,
                                        fontSize = 22.sp,
                                        modifier = Modifier.clearAndSetSemantics {},
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                        )
                        SettingSwitchRow(
                            checked = settings.notesEnabled,
                            onCheckedChange = onNotesEnabledChange,
                            icon = Icons.Rounded.EditNote,
                            label = stringResource(R.string.settings_notes),
                            supporting = stringResource(
                                R.string.settings_notes_supporting,
                            ),
                            shapes = ListItemDefaults.segmentedShapes(index = 1, count = 2),
                        )
                    }
                }

                item(key = "media") {
                    SettingsSectionHeader(R.string.settings_section_media)
                }
                item(key = "media-group") {
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        SettingSwitchRow(
                            checked = settings.voiceBackgroundPlayback,
                            onCheckedChange = onVoiceBackgroundPlaybackChange,
                            icon = Icons.Rounded.GraphicEq,
                            label = stringResource(R.string.settings_voice_background),
                            supporting = stringResource(
                                R.string.settings_voice_background_supporting,
                            ),
                            shapes = ListItemDefaults.segmentedShapes(index = 0, count = 3),
                        )
                        fork.ForkCacheLimitSetting(
                            shapes = ListItemDefaults.segmentedShapes(index = 1, count = 3),
                        )
                        SettingActionRow(
                            onClick = { confirmClearCache = true },
                            icon = Icons.Rounded.DeleteSweep,
                            label = stringResource(R.string.settings_clear_cache),
                            supporting = stringResource(R.string.settings_clear_cache_supporting),
                            shapes = ListItemDefaults.segmentedShapes(index = 2, count = 3),
                            trailing = {
                                SettingsTrailingPill(
                                    text = stringResource(R.string.settings_clear_cache_confirm),
                                )
                            },
                        )
                    }
                }

                item(key = "notifications") {
                    SettingsSectionHeader(R.string.settings_section_notifications)
                }
                item(key = "notifications-group") {
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        SegmentedListItem(
                            shapes = ListItemDefaults.segmentedShapes(index = 0, count = 2),
                            colors = settingsRowColors(),
                            content = {
                                Column {
                                    Text(
                                        text = stringResource(R.string.settings_background_sync),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    BackgroundSyncModeGroup(
                                        selected = settings.backgroundSyncMode,
                                        adaptiveSelected = settings.usesAdaptiveSync,
                                        onSelect = onBackgroundSyncModeChange,
                                        onSelectAdaptive = { onAdaptiveSyncChange(settings.adaptiveSync.copy(enabled = true)) },
                                    )
                                    if (settings.usesAdaptiveSync) {
                                        Spacer(Modifier.height(12.dp))
                                        AdaptiveSyncOptions(settings.adaptiveSync, onAdaptiveSyncChange)
                                    }
                                }
                            },
                            supportingContent = {
                                Text(stringResource(
                                    if (settings.usesAdaptiveSync) R.string.instadmx_sync_adaptive_summary
                                    else settings.backgroundSyncMode.supportingRes(),
                                ))
                            },
                        )
                        SettingSwitchRow(
                            checked = settings.showNotificationPreviews,
                            onCheckedChange = onShowNotificationPreviewsChange,
                            icon = Icons.Rounded.Notifications,
                            label = stringResource(R.string.settings_notification_previews),
                            supporting = stringResource(
                                R.string.settings_notification_previews_supporting,
                            ),
                            shapes = ListItemDefaults.segmentedShapes(index = 1, count = 2),
                        )
                    }
                }

                item(key = "about") {
                    SettingsSectionHeader(R.string.settings_section_about)
                }
                item(key = "about-group") {
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        SettingSwitchRow(
                            checked = settings.autoCheckUpdates,
                            onCheckedChange = onAutoCheckUpdatesChange,
                            icon = Icons.Rounded.Sync,
                            label = stringResource(R.string.settings_auto_check_updates),
                            supporting = stringResource(
                                R.string.settings_auto_check_updates_supporting,
                            ),
                            shapes = ListItemDefaults.segmentedShapes(index = 0, count = 3),
                        )
                        SettingActionRow(
                            onClick = {
                                val shown = when (val current = updateState) {
                                    is UpdateState.Available -> current.update to current.apk
                                    is UpdateState.Downloading -> current.update to current.apk
                                    else -> null
                                }
                                if (shown != null) updateDialog = shown else onCheckUpdates()
                            },
                            icon = Icons.Rounded.Refresh,
                            label = stringResource(R.string.settings_check_updates),
                            supporting = stringResource(
                                R.string.settings_check_updates_supporting,
                                installedVersion,
                                updateStateLabel(updateState),
                            ),
                            shapes = ListItemDefaults.segmentedShapes(index = 1, count = 3),
                            trailing = {
                                when (val current = updateState) {
                                    is UpdateState.Downloading -> {
                                        val animatedProgress = animateFloatAsState(
                                            targetValue = current.fraction.coerceIn(0f, 1f),
                                            animationSpec = WavyProgressIndicatorDefaults.ProgressAnimationSpec,
                                            label = "updateDownloadProgress",
                                        )
                                        val density = LocalDensity.current
                                        val stroke = remember(density) {
                                            Stroke(
                                                width = with(density) { 2.5.dp.toPx() },
                                                cap = StrokeCap.Round,
                                            )
                                        }
                                        CircularWavyProgressIndicator(
                                            progress = { animatedProgress.value },
                                            modifier = Modifier.size(28.dp),
                                            stroke = stroke,
                                            trackStroke = stroke,
                                            gapSize = 2.dp,
                                            wavelength = 10.dp,
                                        )
                                    }
                                    UpdateState.Checking -> LoadingIndicator(
                                        modifier = Modifier.size(24.dp),
                                    )
                                    else -> SettingsTrailingPill(
                                        text = stringResource(
                                            R.string.settings_check_updates_action,
                                        ),
                                    )
                                }
                            },
                        )
                        SettingActionRow(
                            onClick = onOpenDiagnostics,
                            icon = Icons.Rounded.BugReport,
                            label = stringResource(R.string.settings_diagnostics),
                            supporting = stringResource(R.string.settings_diagnostics_supporting),
                            shapes = ListItemDefaults.segmentedShapes(index = 2, count = 3),
                            trailing = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    if (showEmojiPicker) {
        EmojiPickerDialog(
            onPick = { emoji ->
                showEmojiPicker = false
                onDoubleTapEmojiChange(emoji)
            },
            onDismiss = { showEmojiPicker = false },
            title = stringResource(R.string.settings_choose_reaction),
        )
    }

    updateDialog?.let { (update, apk) ->
        UpdateDialog(
            update = update,
            apk = apk,
            state = updateState,
            canInstall = canInstall,
            onInstall = onInstallUpdate,
            onOpenInstallPermission = { UpdateInstaller.openInstallPermission(context) },
            onDismiss = { updateDialog = null },
        )
    }

    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { if (!clearingCache) confirmClearCache = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteSweep,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text(stringResource(R.string.settings_clear_cache_title)) },
            text = { Text(stringResource(R.string.settings_clear_cache_body)) },
            confirmButton = {
                Button(
                    enabled = !clearingCache,
                    shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    onClick = {
                        haptic.confirm()
                        scope.launch {
                            clearingCache = true
                            val cleared = runCatching { onClearMediaCache() }.isSuccess
                            clearingCache = false
                            confirmClearCache = false
                            Toast.makeText(
                                context,
                                if (cleared) {
                                    R.string.settings_clear_cache_done
                                } else {
                                    R.string.settings_clear_cache_failed
                                },
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                ) {
                    Text(stringResource(R.string.settings_clear_cache_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !clearingCache,
                    shapes = ButtonDefaults.shapes(),
                    onClick = { confirmClearCache = false },
                ) {
                    Text(stringResource(R.string.chat_cancel))
                }
            },
        )
    }
}

@Composable
private fun updateStateLabel(state: UpdateState): String = when (state) {
    UpdateState.Idle -> stringResource(R.string.updates_state_up_to_date)
    UpdateState.Checking -> stringResource(R.string.updates_state_checking)
    is UpdateState.Available -> stringResource(
        R.string.updates_state_available,
        state.update.version,
    )
    is UpdateState.Downloading -> stringResource(
        R.string.updates_state_downloading,
        (state.fraction * 100).toInt(),
    )
    UpdateState.Installing -> stringResource(R.string.updates_state_installing)
    is UpdateState.Failed -> state.message ?: stringResource(R.string.updates_check_failed)
}

@Composable
internal fun SettingsSectionHeader(@StringRes title: Int) {
    Text(
        text = stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

@Composable
private fun ThemeModeGroup(
    selected: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
) {
    val modes = ThemeMode.entries
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        modes.forEachIndexed { index, mode ->
            ToggleButton(
                checked = mode == selected,
                onCheckedChange = {
                    // Tapping the mode already selected keeps its state, so it
                    // gets no tick.
                    if (mode != selected) haptic.segmentTick()
                    onSelect(mode)
                },
                buttonSize = ToggleButtonSize.Small,
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    modes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics { role = Role.RadioButton },
            ) {
                Text(
                    text = stringResource(mode.labelRes()),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector,
    label: String,
    supporting: String,
    shapes: ListItemShapes,
    enabled: Boolean = true,
) {
    val haptic = LocalHapticFeedback.current
    SegmentedListItem(
        onClick = {
            haptic.toggle(!checked)
            onCheckedChange(!checked)
        },
        shapes = shapes,
        enabled = enabled,
        modifier = Modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        },
        leadingContent = { SettingsIconChip(icon) },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                thumbContent = if (checked) {
                    {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(SwitchDefaults.IconSize),
                        )
                    }
                } else {
                    null
                },
            )
        },
        supportingContent = { Text(supporting) },
        colors = settingsRowColors(),
        content = {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
            )
        },
    )
}

@Composable
internal fun SettingActionRow(
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
    supporting: String,
    shapes: ListItemShapes,
    trailing: @Composable () -> Unit,
) {
    SegmentedListItem(
        onClick = onClick,
        shapes = shapes,
        leadingContent = { SettingsIconChip(icon) },
        trailingContent = trailing,
        supportingContent = { Text(supporting) },
        colors = settingsRowColors(),
        content = {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
            )
        },
    )
}

@Composable
internal fun SettingsTrailingPill(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun SettingsIconChip(icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun settingsRowColors() = ListItemDefaults.segmentedColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    supportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun BackgroundSyncModeGroup(
    selected: BackgroundSyncMode,
    adaptiveSelected: Boolean,
    onSelect: (BackgroundSyncMode) -> Unit,
    onSelectAdaptive: () -> Unit,
) {
    val modes = listOf(BackgroundSyncMode.Live, BackgroundSyncMode.Periodic, null)
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        modes.forEachIndexed { index, mode ->
            val checked = if (mode == null) adaptiveSelected else !adaptiveSelected && mode == selected
            ToggleButton(
                checked = checked,
                onCheckedChange = {
                    if (!checked) {
                        haptic.segmentTick()
                        if (mode == null) onSelectAdaptive() else onSelect(mode)
                    }
                },
                buttonSize = ToggleButtonSize.Small,
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    modes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics { role = Role.RadioButton },
            ) {
                Text(
                    text = stringResource(mode?.labelRes() ?: R.string.instadmx_sync_adaptive),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun ThemeMode.labelRes(): Int = when (this) {
    ThemeMode.System -> R.string.settings_theme_system
    ThemeMode.Light -> R.string.settings_theme_light
    ThemeMode.Dark -> R.string.settings_theme_dark
}

private fun BackgroundSyncMode.labelRes(): Int = when (this) {
    BackgroundSyncMode.Live -> R.string.settings_background_sync_live
    BackgroundSyncMode.Periodic -> R.string.settings_background_sync_periodic
}

private fun BackgroundSyncMode.supportingRes(): Int = when (this) {
    BackgroundSyncMode.Live -> R.string.settings_background_sync_live_supporting
    BackgroundSyncMode.Periodic -> R.string.settings_background_sync_periodic_supporting
}

@Preview(name = "Settings light", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun SettingsLightPreview() {
    InstaDMTheme(darkTheme = false, dynamicColor = false) {
        SettingsScreen(
            settings = AppSettings(),
            onThemeModeChange = {},
            forkSettings = remember { SettingsStore() },
            onDynamicColorChange = {},
            onDoubleTapEmojiChange = {},
            onSendTypingChange = {},
            onSendReadReceiptsChange = {},
            onShowNotificationPreviewsChange = {},
            onBackgroundSyncModeChange = {},
            onAdaptiveSyncChange = {},
            onVoiceBackgroundPlaybackChange = {},
            onNotesEnabledChange = {},
            onAutoCheckUpdatesChange = {},
            updateState = UpdateState.Idle,
            installedVersion = "1.0",
            onCheckUpdates = {},
            onInstallUpdate = {},
            onClearMediaCache = {},
            onOpenDiagnostics = {},
            onBack = {},
        )
    }
}

@Preview(
    name = "Settings dark",
    showBackground = true,
    widthDp = 390,
    heightDp = 844,
    backgroundColor = 0xFF10131C,
)
@Composable
private fun SettingsDarkPreview() {
    InstaDMTheme(darkTheme = true, dynamicColor = false) {
        SettingsScreen(
            settings = AppSettings(),
            onThemeModeChange = {},
            forkSettings = remember { SettingsStore() },
            onDynamicColorChange = {},
            onDoubleTapEmojiChange = {},
            onSendTypingChange = {},
            onSendReadReceiptsChange = {},
            onShowNotificationPreviewsChange = {},
            onBackgroundSyncModeChange = {},
            onAdaptiveSyncChange = {},
            onVoiceBackgroundPlaybackChange = {},
            onNotesEnabledChange = {},
            onAutoCheckUpdatesChange = {},
            updateState = UpdateState.Idle,
            installedVersion = "1.0",
            onCheckUpdates = {},
            onInstallUpdate = {},
            onClearMediaCache = {},
            onOpenDiagnostics = {},
            onBack = {},
        )
    }
}
