package com.goldrift.instadm.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import com.goldrift.instadm.data.appearanceBubblePadding
import com.goldrift.instadm.ui.chat.ClusterPosition
import com.goldrift.instadm.ui.chat.bubbleShape
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.saveable.rememberSaveable
import com.goldrift.instadm.data.AppearancePreset
import com.goldrift.instadm.data.AppearanceColorSlot
import com.goldrift.instadm.data.AppearanceDraft
import com.goldrift.instadm.data.InboxAppearance
import com.goldrift.instadm.data.InboxDensity
import com.goldrift.instadm.data.ThemeMode
import com.goldrift.instadm.ui.chat.sampleConversations
import com.goldrift.instadm.ui.inbox.ConversationRow
import com.goldrift.instadm.ui.inbox.InboxFilterBar
import com.goldrift.instadm.data.visibleInboxRows
import com.goldrift.instadm.ui.theme.InstaDMTheme
import com.goldrift.instadm.ui.theme.rgbColor
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.R
import com.goldrift.instadm.data.AppearanceProfile
import com.goldrift.instadm.data.ChatAppearance
import com.goldrift.instadm.data.ChatWallpaper
import com.goldrift.instadm.data.MessageDensity
import com.goldrift.instadm.data.appearanceRgbText
import com.goldrift.instadm.ui.theme.LocalMessageBubbleColors
import com.goldrift.instadm.ui.theme.LocalChatAppearance
import com.goldrift.instadm.ui.theme.chatWallpaper
import com.goldrift.instadm.ui.theme.withChatFont
import kotlin.math.roundToInt

@Composable
internal fun ChatAppearanceSettings(profile: AppearanceProfile, revision: Long, onApply: (AppearanceDraft) -> Boolean) {
    var encodedDraft by rememberSaveable(profile.encode(), revision) { mutableStateOf(AppearanceDraft(profile, revision = revision).encode()) }
    val session = AppearanceDraft.restore(encodedDraft, profile, revision)
    val draft = session.value
    val appearance = draft.chat
    fun mutate(transform: (AppearanceDraft) -> AppearanceDraft) {
        encodedDraft = transform(AppearanceDraft.restore(encodedDraft, profile, revision)).encode()
    }
    fun updateProfile(transform: (AppearanceProfile) -> AppearanceProfile) { mutate { it.withValue(transform(it.value)) } }
    fun update(transform: (ChatAppearance) -> ChatAppearance) = updateProfile { it.copy(chat = transform(it.chat)) }
    fun apply() {
        val latest = AppearanceDraft.restore(encodedDraft, profile, revision)
        if (latest.canApply && onApply(latest)) encodedDraft = latest.discard().encode()
    }
    var inboxPreview by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.idmx_visual_editor), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.idmx_editor_hint), style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !inboxPreview, onClick = { inboxPreview = false }, label = { Text(stringResource(R.string.idmx_preview_chat)) })
            FilterChip(selected = inboxPreview, onClick = { inboxPreview = true }, label = { Text(stringResource(R.string.idmx_preview_inbox)) })
        }
        InstaDMTheme(darkTheme = draft.themeMode.isDark(isSystemInDarkTheme()), dynamicColor = draft.dynamicColor, chatAppearance = appearance) {
            if (inboxPreview) InboxAppearancePreview() else AppearancePreview(appearance)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { apply() }, enabled = session.canApply, modifier = Modifier.testTag("appearance-apply-top")) { Text(stringResource(R.string.idmx_apply_draft)) }
            TextButton(onClick = { mutate { it.discard() } }, enabled = session.isDirty, modifier = Modifier.testTag("appearance-discard-top")) { Text(stringResource(R.string.idmx_discard_draft)) }
        }
        Text(stringResource(R.string.idmx_presets), style = MaterialTheme.typography.titleSmall)
        for (preset in AppearancePreset.entries) {
            TextButton(onClick = { mutate { it.preset(preset) } }) { Text(stringResource(when (preset) {
                AppearancePreset.Default -> R.string.idmx_preset_default
                AppearancePreset.Compact -> R.string.idmx_preset_compact
                AppearancePreset.Midnight -> R.string.idmx_preset_midnight
                AppearancePreset.Ocean -> R.string.idmx_preset_ocean
            })) }
        }
        Text(stringResource(R.string.idmx_editor_theme), style = MaterialTheme.typography.titleSmall)
        for (mode in ThemeMode.entries) {
            FilterChip(selected = draft.themeMode == mode, onClick = { updateProfile { it.copy(themeMode = mode) } }, label = { Text(stringResource(when (mode) {
                ThemeMode.System -> R.string.idmx_theme_system
                ThemeMode.Light -> R.string.idmx_theme_light
                ThemeMode.Dark -> R.string.idmx_theme_dark
            })) })
        }
        AppearanceSwitch(R.string.idmx_editor_dynamic, draft.dynamicColor) { checked -> updateProfile { it.copy(dynamicColor = checked) } }
        AppearanceSwitch(R.string.idmx_amoled, appearance.amoled) { checked -> update { it.copy(amoled = checked) } }
        for ((slot, label) in listOf(AppearanceColorSlot.Accent to R.string.idmx_accent_color,
            AppearanceColorSlot.Outgoing to R.string.idmx_outgoing_color, AppearanceColorSlot.Incoming to R.string.idmx_incoming_color)) {
            ColorEditor(label, session, slot) { mutate { current -> current.editColor(slot, it) } }
        }
        Text(stringResource(R.string.idmx_wallpaper), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = {
            val choices = ChatWallpaper.entries
            update { it.copy(wallpaper = choices[(it.wallpaper.ordinal + 1) % choices.size]) }
        }) { Text(stringResource(when (appearance.wallpaper) {
            ChatWallpaper.Default -> R.string.idmx_wallpaper_default
            ChatWallpaper.Accent -> R.string.idmx_wallpaper_accent
            ChatWallpaper.Ocean -> R.string.idmx_wallpaper_ocean
            ChatWallpaper.Forest -> R.string.idmx_wallpaper_forest
        })) }
        Text(stringResource(R.string.idmx_bubble_radius, appearance.bubbleRadius))
        Slider(value = appearance.bubbleRadius.toFloat(), onValueChange = { radius -> update { it.copy(bubbleRadius = radius.roundToInt()) } }, valueRange = 0f..32f, steps = 31)
        Text(stringResource(R.string.idmx_chat_font, appearance.fontPercent))
        Slider(value = appearance.fontPercent.toFloat(), onValueChange = { percent -> update { it.copy(fontPercent = percent.roundToInt()) } }, valueRange = 85f..150f, steps = 12)
        Text(stringResource(R.string.idmx_chat_density), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = {
            val choices = MessageDensity.entries
            update { it.copy(density = choices[(it.density.ordinal + 1) % choices.size]) }
        }) { Text(stringResource(when (appearance.density) {
            MessageDensity.Compact -> R.string.idmx_density_compact
            MessageDensity.Standard -> R.string.idmx_density_standard
            MessageDensity.Spacious -> R.string.idmx_density_spacious
        })) }
        AppearanceSwitch(R.string.idmx_swipe_reply, appearance.swipeReply) { checked -> update { it.copy(swipeReply = checked) } }
        AppearanceSwitch(R.string.idmx_double_tap, appearance.doubleTapReaction) { checked -> update { it.copy(doubleTapReaction = checked) } }
        InboxAppearanceSettings(appearance.inbox) { transform -> update { it.copy(inbox = transform(it.inbox)) } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { apply() }, enabled = session.canApply, modifier = Modifier.testTag("appearance-apply-bottom")) { Text(stringResource(R.string.idmx_apply_draft)) }
            TextButton(onClick = { mutate { it.discard() } }, enabled = session.isDirty, modifier = Modifier.testTag("appearance-discard-bottom")) { Text(stringResource(R.string.idmx_discard_draft)) }
        }
    }
}

@Composable
private fun InboxAppearanceSettings(appearance: InboxAppearance, onChange: ((InboxAppearance) -> InboxAppearance) -> Unit) {
    Text(stringResource(R.string.idmx_inbox_appearance), style = MaterialTheme.typography.titleMedium)
    for (density in InboxDensity.entries) {
        FilterChip(selected = appearance.density == density, onClick = { onChange { it.copy(density = density) } }, label = { Text(stringResource(when (density) {
            InboxDensity.Compact -> R.string.idmx_inbox_compact
            InboxDensity.Standard -> R.string.idmx_inbox_standard
            InboxDensity.Spacious -> R.string.idmx_inbox_spacious
        })) })
    }
    AppearanceSwitch(R.string.idmx_inbox_avatars, appearance.avatars) { checked -> onChange { it.copy(avatars = checked) } }
    AppearanceSwitch(R.string.idmx_inbox_previews, appearance.previews) { checked -> onChange { it.copy(previews = checked) } }
    AppearanceSwitch(R.string.idmx_inbox_timestamps, appearance.timestamps) { checked -> onChange { it.copy(timestamps = checked) } }
    AppearanceSwitch(R.string.idmx_inbox_filter, appearance.filterBar) { checked -> onChange { it.copy(filterBar = checked) } }
}

@Composable
private fun InboxAppearancePreview() {
    val samples = remember { sampleConversations().take(3).mapIndexed { index, row ->
        if (index == 2) row.copy(markedUnread = true) else row
    } }
    val appearance = LocalChatAppearance.current.inbox
    var unreadOnly by rememberSaveable(appearance.filterBar) { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Column {
            if (appearance.filterBar) InboxFilterBar(unreadOnly, onChange = { unreadOnly = it })
            visibleInboxRows(samples, appearance.filterBar, unreadOnly) { it.hasUnread }.forEach { conversation ->
                ConversationRow(conversation, selected = conversation.markedUnread, typing = conversation.id == samples.first().id,
                    typingSenders = emptyList(), onClick = {}, interactive = false)
            }
        }
    }
}

@Composable
private fun AppearancePreview(appearance: ChatAppearance) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().chatWallpaper(MaterialTheme.colorScheme, appearance).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            PreviewBubble(stringResource(R.string.idmx_preview_incoming), false, ClusterPosition.First, appearance, Modifier.align(Alignment.Start))
            Spacer(Modifier.height(appearance.density.joinedDp.dp))
            PreviewBubble(stringResource(R.string.idmx_preview_incoming_followup), false, ClusterPosition.Last, appearance, Modifier.align(Alignment.Start))
            Spacer(Modifier.height(appearance.density.separatedDp.dp))
            PreviewBubble(stringResource(R.string.idmx_preview_outgoing), true, ClusterPosition.Solo, appearance, Modifier.align(Alignment.End))
        }
    }
}

@Composable
private fun PreviewBubble(text: String, mine: Boolean, position: ClusterPosition, appearance: ChatAppearance, modifier: Modifier) {
    val colors = LocalMessageBubbleColors.current
    val padding = appearanceBubblePadding(attachmentOrEmoji = false, edited = false)
    Surface(
        shape = bubbleShape(mine, position, appearance.bubbleRadius),
        color = if (mine) colors.outgoing else colors.incoming,
        contentColor = if (mine) colors.onOutgoing else colors.onIncoming,
        modifier = modifier.widthIn(max = 300.dp),
    ) {
        Text(text, modifier = Modifier.padding(start = padding.horizontalDp.dp, end = padding.horizontalDp.dp,
            top = padding.topDp.dp, bottom = padding.bottomDp.dp), style = MaterialTheme.typography.bodyLarge.withChatFont(appearance))
    }
}

@Composable
private fun AppearanceSwitch(@StringRes label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ColorEditor(@StringRes label: Int, session: AppearanceDraft, slot: AppearanceColorSlot, onChange: (String) -> Unit) {
    val value = session.colorText(slot)
    val rgb = slot.rgb(session.value.chat)
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(stringResource(label)) },
            placeholder = { Text("#RRGGBB") },
            isError = session.invalidColor(slot),
            supportingText = { Text(stringResource(if (session.invalidColor(slot)) R.string.idmx_color_invalid else R.string.idmx_color_live_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("appearance-color-${slot.name}"),
        )
        for (paletteRow in listOf(listOf(0x426ed1, 0x8055c7), listOf(0x25845e, 0xc04569))) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (swatch in paletteRow) {
                    FilterChip(selected = rgb == swatch && !session.invalidColor(slot), onClick = { onChange(appearanceRgbText(swatch)) }, label = { Text(appearanceRgbText(swatch)) }, leadingIcon = {
                        Surface(modifier = Modifier.size(16.dp), color = rgbColor(swatch), shape = RoundedCornerShape(4.dp)) {}
                    })
                }
            }
        }
        TextButton(onClick = { onChange("") }, enabled = rgb != null || value.isNotEmpty()) {
            Text(stringResource(R.string.idmx_color_default))
        }
    }
}
