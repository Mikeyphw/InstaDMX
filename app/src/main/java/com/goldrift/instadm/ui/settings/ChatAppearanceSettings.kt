package com.goldrift.instadm.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.R
import com.goldrift.instadm.data.AppearanceProfile
import com.goldrift.instadm.data.ChatAppearance
import com.goldrift.instadm.data.ChatWallpaper
import com.goldrift.instadm.data.MessageDensity
import com.goldrift.instadm.data.appearanceRgbText
import com.goldrift.instadm.data.parseAppearanceRgb
import com.goldrift.instadm.ui.theme.LocalMessageBubbleColors
import com.goldrift.instadm.ui.theme.chatWallpaper
import com.goldrift.instadm.ui.theme.withChatFont
import kotlin.math.roundToInt

@Composable
internal fun ChatAppearanceSettings(profile: AppearanceProfile, onChange: (AppearanceProfile) -> Unit) {
    val appearance = profile.chat
    fun update(value: ChatAppearance) = onChange(profile.copy(chat = value))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.idmx_appearance_preview), style = MaterialTheme.typography.titleMedium)
        AppearancePreview(appearance)
        AppearanceSwitch(R.string.idmx_amoled, appearance.amoled) { update(appearance.copy(amoled = it)) }
        ColorEditor(R.string.idmx_accent_color, appearance.accentRgb) { update(appearance.copy(accentRgb = it)) }
        ColorEditor(R.string.idmx_outgoing_color, appearance.outgoingRgb) { update(appearance.copy(outgoingRgb = it)) }
        ColorEditor(R.string.idmx_incoming_color, appearance.incomingRgb) { update(appearance.copy(incomingRgb = it)) }
        Text(stringResource(R.string.idmx_wallpaper), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = {
            val choices = ChatWallpaper.entries
            update(appearance.copy(wallpaper = choices[(appearance.wallpaper.ordinal + 1) % choices.size]))
        }) { Text(stringResource(when (appearance.wallpaper) {
            ChatWallpaper.Default -> R.string.idmx_wallpaper_default
            ChatWallpaper.Accent -> R.string.idmx_wallpaper_accent
            ChatWallpaper.Ocean -> R.string.idmx_wallpaper_ocean
            ChatWallpaper.Forest -> R.string.idmx_wallpaper_forest
        })) }
        Text(stringResource(R.string.idmx_bubble_radius, appearance.bubbleRadius))
        Slider(value = appearance.bubbleRadius.toFloat(), onValueChange = { update(appearance.copy(bubbleRadius = it.roundToInt())) }, valueRange = 0f..32f, steps = 31)
        Text(stringResource(R.string.idmx_chat_font, appearance.fontPercent))
        Slider(value = appearance.fontPercent.toFloat(), onValueChange = { update(appearance.copy(fontPercent = it.roundToInt())) }, valueRange = 85f..150f, steps = 12)
        Text(stringResource(R.string.idmx_chat_density), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = {
            val choices = MessageDensity.entries
            update(appearance.copy(density = choices[(appearance.density.ordinal + 1) % choices.size]))
        }) { Text(stringResource(when (appearance.density) {
            MessageDensity.Compact -> R.string.idmx_density_compact
            MessageDensity.Standard -> R.string.idmx_density_standard
            MessageDensity.Spacious -> R.string.idmx_density_spacious
        })) }
        AppearanceSwitch(R.string.idmx_swipe_reply, appearance.swipeReply) { update(appearance.copy(swipeReply = it)) }
        AppearanceSwitch(R.string.idmx_double_tap, appearance.doubleTapReaction) { update(appearance.copy(doubleTapReaction = it)) }
    }
}

@Composable
private fun AppearancePreview(appearance: ChatAppearance) {
    val colors = LocalMessageBubbleColors.current
    val shape = RoundedCornerShape(appearance.bubbleRadius.dp)
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().chatWallpaper(MaterialTheme.colorScheme, appearance).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(appearance.density.separatedDp.dp),
        ) {
            Surface(shape = shape, color = colors.incoming, contentColor = colors.onIncoming, modifier = Modifier.align(Alignment.Start)) {
                Text(stringResource(R.string.idmx_preview_incoming), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyLarge.withChatFont(appearance))
            }
            Surface(shape = shape, color = colors.outgoing, contentColor = colors.onOutgoing, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.idmx_preview_outgoing), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyLarge.withChatFont(appearance))
            }
        }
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
private fun ColorEditor(@StringRes label: Int, rgb: Int?, onChange: (Int?) -> Unit) {
    var value by remember(rgb) { mutableStateOf(rgb?.let(::appearanceRgbText).orEmpty()) }
    val parsed = parseAppearanceRgb(value)
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = { if (it.length <= 7) value = it },
            label = { Text(stringResource(label)) },
            placeholder = { Text("#RRGGBB") },
            isError = value.isNotEmpty() && parsed == null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { parsed?.let { onChange(it) } }, enabled = parsed != null && parsed != rgb) {
                Text(stringResource(R.string.idmx_color_apply))
            }
            TextButton(onClick = { value = ""; onChange(null) }, enabled = rgb != null || value.isNotEmpty()) {
                Text(stringResource(R.string.idmx_color_default))
            }
        }
    }
}
