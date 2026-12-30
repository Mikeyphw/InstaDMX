package com.goldrift.instadm.ui.chat

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Report
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.R
import com.goldrift.instadm.ui.components.ConversationAvatar
import com.goldrift.instadm.ui.components.InlineBanner
import com.goldrift.instadm.ui.components.confirm
import com.goldrift.instadm.ui.components.reject
import com.goldrift.instadm.ui.theme.InstaDMTheme
import kotlinx.coroutines.launch

private enum class ConversationSheetMode { Options, MuteDuration }

/**
 * Expressive sheet for inbox conversation actions: pin/unpin, mute/unmute
 * (with a secondary step for choosing a mute duration), and delete chat.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConversationOptionsSheet(
    conversation: Conversation,
    onSetPinned: suspend (pinned: Boolean) -> String?,
    onSetMuted: suspend (muteSeconds: Int) -> String?,
    onDeleteThread: suspend (markAsSpam: Boolean) -> String?,
    onBlockUser: suspend () -> String? = { null },
    onAcceptRequest: suspend () -> String? = { null },
    onDismiss: () -> Unit,
) {
    var mode by remember(conversation.id) { mutableStateOf(ConversationSheetMode.Options) }
    var busy by remember(conversation.id) { mutableStateOf(false) }
    var confirmDelete by remember(conversation.id) { mutableStateOf(false) }
    var confirmSpam by remember(conversation.id) { mutableStateOf(false) }
    var confirmBlock by remember(conversation.id) { mutableStateOf(false) }
    var errorMessage by remember(conversation.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    fun runAction(action: suspend () -> String?) {
        if (busy) return
        busy = true
        errorMessage = null
        scope.launch {
            val error = action()
            busy = false
            if (error == null) {
                haptic.confirm()
                onDismiss()
            } else {
                haptic.reject()
                errorMessage = error
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        ConversationOptionsContent(
            conversation = conversation,
            mode = mode,
            busy = busy,
            errorMessage = errorMessage,
            onDismissError = { errorMessage = null },
            onAcceptRequest = { runAction(onAcceptRequest) },
            onTogglePin = { runAction { onSetPinned(!conversation.isPinned) } },
            onOpenMuteDurations = {
                errorMessage = null
                mode = ConversationSheetMode.MuteDuration
            },
            onBackToOptions = {
                if (!busy) {
                    errorMessage = null
                    mode = ConversationSheetMode.Options
                }
            },
            onSelectMuteSeconds = { seconds -> runAction { onSetMuted(seconds) } },
            onRequestDelete = {
                errorMessage = null
                confirmDelete = true
            },
            onRequestSpam = {
                errorMessage = null
                confirmSpam = true
            },
            onRequestBlock = {
                errorMessage = null
                confirmBlock = true
            },
        )
    }

    if (confirmDelete) {
        if (conversation.isMessageRequest) {
            RequestDeclineDialog(
                conversationName = conversation.contact.name,
                markAsSpam = false,
                busy = busy,
                onConfirm = {
                    confirmDelete = false
                    runAction { onDeleteThread(false) }
                },
                onDismiss = { if (!busy) confirmDelete = false },
            )
        } else {
            DeleteThreadDialog(
                conversationName = conversation.contact.name,
                busy = busy,
                onConfirm = {
                    confirmDelete = false
                    runAction { onDeleteThread(false) }
                },
                onDismiss = { if (!busy) confirmDelete = false },
            )
        }
    }

    if (confirmSpam) {
        RequestDeclineDialog(
            conversationName = conversation.contact.name,
            markAsSpam = true,
            busy = busy,
            onConfirm = {
                confirmSpam = false
                runAction { onDeleteThread(true) }
            },
            onDismiss = { if (!busy) confirmSpam = false },
        )
    }

    if (confirmBlock) {
        BlockUserDialog(
            conversationName = conversation.contact.name,
            busy = busy,
            onConfirm = {
                confirmBlock = false
                runAction(onBlockUser)
            },
            onDismiss = { if (!busy) confirmBlock = false },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConversationOptionsContent(
    conversation: Conversation,
    mode: ConversationSheetMode,
    busy: Boolean,
    errorMessage: String?,
    onDismissError: () -> Unit,
    onAcceptRequest: () -> Unit,
    onTogglePin: () -> Unit,
    onOpenMuteDurations: () -> Unit,
    onBackToOptions: () -> Unit,
    onSelectMuteSeconds: (Int) -> Unit,
    onRequestDelete: () -> Unit,
    onRequestSpam: () -> Unit,
    onRequestBlock: () -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 24.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (mode == ConversationSheetMode.MuteDuration) {
                IconButton(
                    onClick = onBackToOptions,
                    enabled = !busy,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.conversation_options_back),
                    )
                }
                Spacer(Modifier.width(8.dp))
            } else {
                ConversationAvatar(
                    contact = conversation.contact,
                    isGroup = conversation.isGroup,
                    participants = conversation.participants,
                    size = 48.dp,
                )
                Spacer(Modifier.width(16.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (mode == ConversationSheetMode.MuteDuration) {
                        stringResource(R.string.mute_action)
                    } else {
                        conversation.contact.name
                    },
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                val subtitle = when {
                    mode == ConversationSheetMode.MuteDuration ->
                        stringResource(R.string.mute_sheet_subtitle)
                    conversation.isPinned && conversation.isMuted ->
                        stringResource(R.string.conversation_options_pinned_muted)
                    conversation.isPinned ->
                        stringResource(R.string.conversation_options_pinned)
                    conversation.isMuted ->
                        stringResource(R.string.mute_sheet_status_muted)
                    else ->
                        stringResource(R.string.inbox_conversation_options)
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (busy) {
                Spacer(Modifier.width(12.dp))
                LoadingIndicator(modifier = Modifier.size(28.dp))
            }
        }

        AnimatedVisibility(
            visible = errorMessage != null,
            enter = expandVertically(motion.defaultSpatialSpec()) +
                fadeIn(motion.defaultEffectsSpec()),
            exit = shrinkVertically(motion.defaultSpatialSpec()) +
                fadeOut(motion.defaultEffectsSpec()),
        ) {
            val message = errorMessage ?: return@AnimatedVisibility
            InlineBanner(
                text = message,
                icon = Icons.Rounded.ErrorOutline,
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                onDismiss = onDismissError,
            )
        }

        Spacer(Modifier.height(16.dp))

        AnimatedContent(
            targetState = mode,
            transitionSpec = {
                fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
            },
            label = "conversationOptionsMode",
        ) { activeMode ->
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                when (activeMode) {
                    ConversationSheetMode.Options -> if (conversation.isMessageRequest) {
                        val showSpamAction = !conversation.isSpamRequest
                        val blockable = conversation.blockTarget() != null
                        val count = 2 + (if (showSpamAction) 1 else 0) + (if (blockable) 1 else 0)
                        var actionIndex = 0
                        SheetActionRow(
                            icon = Icons.Rounded.Check,
                            label = stringResource(R.string.request_accept_action),
                            supporting = stringResource(R.string.request_accept_supporting),
                            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shapes = ListItemDefaults.segmentedShapes(index = actionIndex++, count = count),
                            enabled = !busy,
                            onClick = onAcceptRequest,
                        )
                        SheetActionRow(
                            icon = Icons.Rounded.DeleteOutline,
                            label = stringResource(R.string.request_decline_action),
                            supporting = stringResource(R.string.request_decline_supporting),
                            iconContainerColor = MaterialTheme.colorScheme.errorContainer,
                            iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
                            labelColor = MaterialTheme.colorScheme.error,
                            shapes = ListItemDefaults.segmentedShapes(index = actionIndex++, count = count),
                            enabled = !busy,
                            onClick = onRequestDelete,
                        )
                        if (showSpamAction) {
                            SheetActionRow(
                                icon = Icons.Rounded.Report,
                                label = stringResource(R.string.request_spam_menu_action),
                                supporting = stringResource(R.string.request_spam_supporting),
                                iconContainerColor = MaterialTheme.colorScheme.errorContainer,
                                iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
                                labelColor = MaterialTheme.colorScheme.error,
                                shapes = ListItemDefaults.segmentedShapes(index = actionIndex++, count = count),
                                enabled = !busy,
                                onClick = onRequestSpam,
                            )
                        }
                        if (blockable) {
                            SheetActionRow(
                                icon = Icons.Rounded.Block,
                                label = stringResource(R.string.block_user_action),
                                supporting = stringResource(R.string.block_user_supporting),
                                iconContainerColor = MaterialTheme.colorScheme.errorContainer,
                                iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
                                labelColor = MaterialTheme.colorScheme.error,
                                shapes = ListItemDefaults.segmentedShapes(index = actionIndex, count = count),
                                enabled = !busy,
                                onClick = onRequestBlock,
                            )
                        }
                    } else {
                        val blockable = conversation.blockTarget() != null
                        val count = 3 + (if (blockable) 1 else 0)
                        var actionIndex = 0
                        SheetActionRow(
                            icon = Icons.Rounded.PushPin,
                            label = stringResource(
                                if (conversation.isPinned) R.string.unpin_action else R.string.pin_action,
                            ),
                            supporting = stringResource(
                                if (conversation.isPinned) {
                                    R.string.unpin_action_supporting
                                } else {
                                    R.string.pin_action_supporting
                                },
                            ),
                            iconContainerColor = if (conversation.isPinned) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                            iconContentColor = if (conversation.isPinned) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            shapes = ListItemDefaults.segmentedShapes(index = actionIndex++, count = count),
                            enabled = !busy,
                            onClick = onTogglePin,
                        )
                        if (conversation.isMuted) {
                            SheetActionRow(
                                icon = Icons.Rounded.NotificationsActive,
                                label = stringResource(R.string.mute_unmute_action),
                                supporting = stringResource(R.string.mute_unmute_supporting),
                                iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                shapes = ListItemDefaults.segmentedShapes(index = actionIndex++, count = count),
                                enabled = !busy,
                                onClick = { onSelectMuteSeconds(UNMUTE_SECONDS) },
                            )
                        } else {
                            SheetActionRow(
                                icon = Icons.Rounded.NotificationsOff,
                                label = stringResource(R.string.mute_action),
                                supporting = stringResource(R.string.mute_action_supporting),
                                iconContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                iconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                shapes = ListItemDefaults.segmentedShapes(index = actionIndex++, count = count),
                                enabled = !busy,
                                onClick = onOpenMuteDurations,
                            )
                        }
                        if (blockable) {
                            SheetActionRow(
                                icon = Icons.Rounded.Block,
                                label = stringResource(R.string.block_user_action),
                                supporting = stringResource(R.string.block_user_supporting),
                                iconContainerColor = MaterialTheme.colorScheme.errorContainer,
                                iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
                                labelColor = MaterialTheme.colorScheme.error,
                                shapes = ListItemDefaults.segmentedShapes(index = actionIndex++, count = count),
                                enabled = !busy,
                                onClick = onRequestBlock,
                            )
                        }
                        SheetActionRow(
                            icon = Icons.Rounded.DeleteOutline,
                            label = stringResource(R.string.delete_thread_action),
                            supporting = stringResource(R.string.delete_thread_supporting),
                            iconContainerColor = MaterialTheme.colorScheme.errorContainer,
                            iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
                            labelColor = MaterialTheme.colorScheme.error,
                            shapes = ListItemDefaults.segmentedShapes(index = actionIndex, count = count),
                            enabled = !busy,
                            onClick = onRequestDelete,
                        )
                    }

                    ConversationSheetMode.MuteDuration -> {
                        val durations = MuteDuration.entries
                        durations.forEachIndexed { index, duration ->
                            val isForever = duration == MuteDuration.Forever
                            SheetActionRow(
                                icon = duration.icon(),
                                label = stringResource(duration.labelRes()),
                                supporting = stringResource(duration.supportingRes()),
                                iconContainerColor = if (isForever) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                },
                                iconContentColor = if (isForever) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                shapes = ListItemDefaults.segmentedShapes(
                                    index = index,
                                    count = durations.size,
                                ),
                                enabled = !busy,
                                onClick = { onSelectMuteSeconds(duration.seconds) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    supporting: String,
    iconContainerColor: Color,
    iconContentColor: Color,
    shapes: ListItemShapes,
    enabled: Boolean,
    onClick: () -> Unit,
    labelColor: Color = Color.Unspecified,
) {
    SegmentedListItem(
        onClick = onClick,
        enabled = enabled,
        shapes = shapes,
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(iconContainerColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconContentColor,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
        supportingContent = { Text(supporting) },
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            supportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        content = {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = labelColor,
            )
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DeleteThreadDialog(
    conversationName: String,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val title = if (conversationName.isNotBlank()) {
        stringResource(R.string.delete_thread_title, conversationName)
    } else {
        stringResource(R.string.delete_thread_title_fallback)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(title) },
        text = { Text(stringResource(R.string.delete_thread_body)) },
        confirmButton = {
            Button(
                enabled = !busy,
                shapes = ButtonDefaults.shapes(),
                onClick = {
                    haptic.reject()
                    onConfirm()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(R.string.delete_thread_confirm))
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy,
                shapes = ButtonDefaults.shapes(),
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.chat_cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BlockUserDialog(
    conversationName: String,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val title = if (conversationName.isNotBlank()) {
        stringResource(R.string.block_user_title, conversationName)
    } else {
        stringResource(R.string.block_user_title_fallback)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Block,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(title) },
        text = { Text(stringResource(R.string.block_user_body)) },
        confirmButton = {
            Button(
                enabled = !busy,
                shapes = ButtonDefaults.shapes(),
                onClick = {
                    haptic.reject()
                    onConfirm()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(R.string.block_user_confirm))
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy,
                shapes = ButtonDefaults.shapes(),
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.chat_cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RequestDeclineDialog(
    conversationName: String,
    markAsSpam: Boolean,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val title = when {
        markAsSpam && conversationName.isNotBlank() ->
            stringResource(R.string.request_spam_title, conversationName)
        markAsSpam ->
            stringResource(R.string.request_spam_title_fallback)
        conversationName.isNotBlank() ->
            stringResource(R.string.request_decline_title, conversationName)
        else ->
            stringResource(R.string.request_decline_title_fallback)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (markAsSpam) Icons.Rounded.Report else Icons.Rounded.DeleteOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(title) },
        text = {
            Text(
                stringResource(
                    if (markAsSpam) R.string.request_spam_body else R.string.request_decline_body,
                ),
            )
        },
        confirmButton = {
            Button(
                enabled = !busy,
                shapes = ButtonDefaults.shapes(),
                onClick = {
                    haptic.reject()
                    onConfirm()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(
                    stringResource(
                        if (markAsSpam) R.string.request_spam_confirm else R.string.delete_thread_confirm,
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy,
                shapes = ButtonDefaults.shapes(),
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.chat_cancel))
            }
        },
    )
}

private fun MuteDuration.icon(): ImageVector = when (this) {
    MuteDuration.OneHour -> Icons.Rounded.Timer
    MuteDuration.EightHours -> Icons.Rounded.Bedtime
    MuteDuration.TwentyFourHours -> Icons.Rounded.Today
    MuteDuration.Forever -> Icons.Rounded.NotificationsOff
}

@StringRes
private fun MuteDuration.labelRes(): Int = when (this) {
    MuteDuration.OneHour -> R.string.mute_duration_1h
    MuteDuration.EightHours -> R.string.mute_duration_8h
    MuteDuration.TwentyFourHours -> R.string.mute_duration_24h
    MuteDuration.Forever -> R.string.mute_duration_forever
}

@StringRes
private fun MuteDuration.supportingRes(): Int = when (this) {
    MuteDuration.OneHour -> R.string.mute_duration_1h_supporting
    MuteDuration.EightHours -> R.string.mute_duration_8h_supporting
    MuteDuration.TwentyFourHours -> R.string.mute_duration_24h_supporting
    MuteDuration.Forever -> R.string.mute_duration_forever_supporting
}

@Preview(showBackground = true)
@Composable
private fun ConversationOptionsPreview() {
    InstaDMTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            ConversationOptionsContent(
                conversation = sampleConversations().first(),
                mode = ConversationSheetMode.Options,
                busy = false,
                errorMessage = null,
                onDismissError = {},
                onAcceptRequest = {},
                onTogglePin = {},
                onOpenMuteDurations = {},
                onBackToOptions = {},
                onSelectMuteSeconds = {},
                onRequestDelete = {},
                onRequestSpam = {},
                onRequestBlock = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ConversationOptionsMuteDurationsPreview() {
    InstaDMTheme(dynamicColor = false, darkTheme = true) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            ConversationOptionsContent(
                conversation = sampleConversations().first(),
                mode = ConversationSheetMode.MuteDuration,
                busy = false,
                errorMessage = null,
                onDismissError = {},
                onAcceptRequest = {},
                onTogglePin = {},
                onOpenMuteDurations = {},
                onBackToOptions = {},
                onSelectMuteSeconds = {},
                onRequestDelete = {},
                onRequestSpam = {},
                onRequestBlock = {},
            )
        }
    }
}
