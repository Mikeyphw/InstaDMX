package com.goldrift.instadm.ui.chat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.R
import com.goldrift.instadm.ui.components.Avatar
import com.goldrift.instadm.ui.components.ConversationAvatar
import com.goldrift.instadm.ui.components.confirm
import com.goldrift.instadm.ui.components.reject
import com.goldrift.instadm.ui.search.SearchUser
import com.goldrift.instadm.ui.theme.InstaDMTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

private val ADD_MEMBER_SEARCH_DEBOUNCE = 350.milliseconds

private enum class GroupSheetMode { Members, AddMembers }

private sealed interface MemberSearchState {
    data object Idle : MemberSearchState
    data object Searching : MemberSearchState
    data class Results(val users: List<SearchUser>) : MemberSearchState
    data class Error(val message: String) : MemberSearchState
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun GroupMembersSheet(
    conversation: Conversation,
    viewerName: String,
    viewerAvatarUrl: String,
    viewerFbid: Long,
    viewerIgId: String,
    onSearchUsers: suspend (String) -> List<SearchUser>,
    onAddMembers: suspend (List<SearchUser>) -> String?,
    onRemoveMember: suspend (ConversationParticipant) -> String?,
    onLeaveGroup: suspend () -> String?,
    onLeftGroup: () -> Unit,
    onDismiss: () -> Unit,
    onRenameGroup: suspend (String) -> String? = { null },
    onChangeGroupAvatar: suspend (Uri) -> String? = { null },
    onRemoveGroupAvatar: suspend () -> String? = { null },
    onSetAdmin: suspend (ConversationParticipant, Boolean) -> String? = { _, _ -> null },
    onChangeChatTheme: (() -> Unit)? = null,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    var mode by remember(conversation.id) { mutableStateOf(GroupSheetMode.Members) }
    var busy by remember(conversation.id) { mutableStateOf(false) }
    var errorMessage by remember(conversation.id) { mutableStateOf<String?>(null) }
    var memberToRemove by remember(conversation.id) { mutableStateOf<ConversationParticipant?>(null) }
    var confirmLeave by remember(conversation.id) { mutableStateOf(false) }
    var renaming by remember(conversation.id) { mutableStateOf(false) }
    var renameError by remember(conversation.id) { mutableStateOf<String?>(null) }
    var confirmRemovePhoto by remember(conversation.id) { mutableStateOf(false) }
    var cropAvatarUri by remember(conversation.id) { mutableStateOf<Uri?>(null) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        errorMessage = null
        cropAvatarUri = uri
    }
    val launchAvatarPicker = {
        avatarPicker.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        val motion = MaterialTheme.motionScheme
        AnimatedContent(
            targetState = mode,
            transitionSpec = {
                fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
            },
            label = "groupSheetMode",
        ) { activeMode ->
            when (activeMode) {
                GroupSheetMode.Members -> GroupMembersContent(
                    conversation = conversation,
                    viewerName = viewerName,
                    viewerAvatarUrl = viewerAvatarUrl,
                    busy = busy,
                    errorMessage = errorMessage,
                    onDismissError = { errorMessage = null },
                    onAddMembersClick = {
                        errorMessage = null
                        mode = GroupSheetMode.AddMembers
                    },
                    onRequestRemove = { participant ->
                        errorMessage = null
                        memberToRemove = participant
                    },
                    onRequestLeave = {
                        errorMessage = null
                        confirmLeave = true
                    },
                    onRenameClick = {
                        errorMessage = null
                        renameError = null
                        renaming = true
                    },
                    onChangePhotoClick = {
                        errorMessage = null
                        launchAvatarPicker()
                    },
                    onRemovePhotoClick = {
                        errorMessage = null
                        confirmRemovePhoto = true
                    },
                    onRequestAdminChange = { participant, admin ->
                        if (!busy) {
                            busy = true
                            errorMessage = null
                            scope.launch {
                                val error = onSetAdmin(participant, admin)
                                busy = false
                                if (error == null) haptic.confirm() else errorMessage = error
                            }
                        }
                    },
                    onChangeChatTheme = onChangeChatTheme,
                )

                GroupSheetMode.AddMembers -> AddMembersContent(
                    conversation = conversation,
                    viewerFbid = viewerFbid,
                    viewerIgId = viewerIgId,
                    busy = busy,
                    errorMessage = errorMessage,
                    onDismissError = { errorMessage = null },
                    onSearchUsers = onSearchUsers,
                    onBack = {
                        if (!busy) {
                            errorMessage = null
                            mode = GroupSheetMode.Members
                        }
                    },
                    onConfirmAdd = { selected ->
                        if (busy || selected.isEmpty()) return@AddMembersContent
                        busy = true
                        errorMessage = null
                        scope.launch {
                            val error = onAddMembers(selected)
                            busy = false
                            if (error == null) {
                                haptic.confirm()
                                mode = GroupSheetMode.Members
                            } else {
                                errorMessage = error
                            }
                        }
                    },
                )
            }
        }
    }

    val target = memberToRemove
    if (target != null) {
        RemoveMemberDialog(
            memberName = target.displayName,
            groupName = conversation.contact.name,
            busy = busy,
            onConfirm = {
                if (busy) return@RemoveMemberDialog
                busy = true
                errorMessage = null
                scope.launch {
                    val error = onRemoveMember(target)
                    busy = false
                    memberToRemove = null
                    if (error != null) {
                        errorMessage = error
                    }
                }
            },
            onDismiss = { if (!busy) memberToRemove = null },
        )
    }

    if (confirmLeave) {
        LeaveGroupDialog(
            groupName = conversation.contact.name,
            busy = busy,
            onConfirm = {
                if (busy) return@LeaveGroupDialog
                busy = true
                errorMessage = null
                scope.launch {
                    val error = onLeaveGroup()
                    busy = false
                    confirmLeave = false
                    if (error == null) {
                        onLeftGroup()
                    } else {
                        errorMessage = error
                    }
                }
            },
            onDismiss = { if (!busy) confirmLeave = false },
        )
    }

    if (renaming) {
        RenameGroupDialog(
            currentTitle = conversation.contact.name,
            busy = busy,
            errorMessage = renameError,
            onSave = { title ->
                if (busy) return@RenameGroupDialog
                busy = true
                renameError = null
                scope.launch {
                    val error = onRenameGroup(title)
                    busy = false
                    if (error == null) {
                        renaming = false
                        haptic.confirm()
                    } else {
                        renameError = error
                    }
                }
            },
            onDismiss = { if (!busy) renaming = false },
        )
    }

    if (confirmRemovePhoto) {
        RemoveGroupPhotoDialog(
            groupName = conversation.contact.name,
            busy = busy,
            onConfirm = {
                if (busy) return@RemoveGroupPhotoDialog
                busy = true
                errorMessage = null
                scope.launch {
                    val error = onRemoveGroupAvatar()
                    busy = false
                    confirmRemovePhoto = false
                    if (error == null) haptic.confirm() else errorMessage = error
                }
            },
            onDismiss = { if (!busy) confirmRemovePhoto = false },
        )
    }

    val cropSource = cropAvatarUri
    if (cropSource != null) {
        GroupAvatarCropDialog(
            source = cropSource,
            onChangeGroupAvatar = onChangeGroupAvatar,
            onCancel = { cropAvatarUri = null },
            onChooseAnother = {
                cropAvatarUri = null
                launchAvatarPicker()
            },
            onUploaded = { cropAvatarUri = null },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun GroupMembersContent(
    conversation: Conversation,
    viewerName: String,
    viewerAvatarUrl: String,
    busy: Boolean,
    errorMessage: String?,
    onDismissError: () -> Unit,
    onAddMembersClick: () -> Unit,
    onRequestRemove: (ConversationParticipant) -> Unit,
    onRequestLeave: () -> Unit,
    onRenameClick: () -> Unit = {},
    onChangePhotoClick: () -> Unit = {},
    onRemovePhotoClick: () -> Unit = {},
    onRequestAdminChange: (ConversationParticipant, Boolean) -> Unit = { _, _ -> },
    onChangeChatTheme: (() -> Unit)? = null,
) {
    val canEditInfo = conversation.viewerIsAdmin
    var photoMenuOpen by remember(conversation.id) { mutableStateOf(false) }
    val memberCount = groupMemberCount(conversation.participants).coerceAtLeast(1)
    val sortedParticipants = remember(conversation.participants) {
        conversation.participants.sortedWith(
            compareByDescending<ConversationParticipant> { it.isAdmin }
                .thenBy { it.displayName.lowercase() },
        )
    }
    val totalRows = sortedParticipants.size + 1

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 24.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                val photoLabel = stringResource(R.string.group_edit_photo_cd)
                ConversationAvatar(
                    contact = conversation.contact,
                    isGroup = true,
                    participants = conversation.participants,
                    size = 48.dp,
                    modifier = if (canEditInfo) {
                        Modifier
                            .clip(CircleShape)
                            .circularHitTest(enabled = !busy)
                            .clickable(
                                enabled = !busy,
                                role = Role.Button,
                                onClickLabel = photoLabel,
                            ) { photoMenuOpen = true }
                            .semantics { contentDescription = photoLabel }
                    } else {
                        Modifier
                    },
                )
                DropdownMenu(
                    expanded = photoMenuOpen,
                    onDismissRequest = { photoMenuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.group_photo_change)) },
                        onClick = {
                            photoMenuOpen = false
                            onChangePhotoClick()
                        },
                    )
                    if (conversation.contact.avatarUrl.isNotBlank()) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.group_photo_remove)) },
                            onClick = {
                                photoMenuOpen = false
                                onRemovePhotoClick()
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = conversation.contact.name,
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .semantics { heading() },
                    )
                    if (canEditInfo) {
                        IconButton(
                            onClick = onRenameClick,
                            enabled = !busy,
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.group_edit_name_cd),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                val countLabel = pluralStringResource(R.plurals.chat_member_count, memberCount, memberCount)
                val subtitle = if (conversation.viewerIsAdmin) {
                    "$countLabel · ${stringResource(R.string.group_viewer_admin_status)}"
                } else {
                    countLabel
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (busy) {
                LoadingIndicator(modifier = Modifier.size(28.dp))
            }
        }

        AnimatedVisibility(visible = errorMessage != null) {
            if (errorMessage != null) {
                SheetErrorBanner(
                    message = errorMessage,
                    onDismiss = onDismissError,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = onAddMembersClick,
                enabled = !busy,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PersonAdd,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.group_add_member),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onChangeChatTheme != null) {
                FilledTonalButton(
                    onClick = onChangeChatTheme,
                    enabled = !busy,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Palette,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.chat_theme_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Text(
            text = stringResource(R.string.group_members_section),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .semantics { heading() },
        )

        val rowColors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            supportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            item(key = "viewer") {
                val displayViewer = viewerName.ifBlank { stringResource(R.string.chat_you) }
                SegmentedListItem(
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = totalRows),
                    colors = rowColors,
                    leadingContent = {
                        Avatar(
                            initials = initialsOf(displayViewer),
                            size = 40.dp,
                            imageUrl = viewerAvatarUrl,
                            colorSeed = displayViewer,
                        )
                    },
                    content = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = displayViewer,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (conversation.viewerIsAdmin) {
                                AdminBadge()
                            }
                        }
                    },
                    supportingContent = if (viewerName.isNotBlank()) {
                        {
                            Text(
                                text = stringResource(R.string.chat_you),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        null
                    },
                )
            }

            itemsIndexed(
                items = sortedParticipants,
                key = { _, participant ->
                    participant.igId.ifBlank { participant.fbid.toString() }
                },
            ) { index, participant ->
                val removable = canRemoveMember(
                    isGroup = conversation.isGroup,
                    viewerIsAdmin = conversation.viewerIsAdmin,
                    target = participant,
                )
                val canChangeRole = canChangeAdminRole(
                    isGroup = conversation.isGroup,
                    viewerIsAdmin = conversation.viewerIsAdmin,
                    target = participant,
                )
                SegmentedListItem(
                    shapes = ListItemDefaults.segmentedShapes(
                        index = index + 1,
                        count = totalRows,
                    ),
                    colors = rowColors,
                    leadingContent = {
                        Avatar(
                            initials = participant.initials,
                            size = 40.dp,
                            imageUrl = participant.avatarUrl,
                            colorSeed = participant.igId.ifBlank { participant.displayName },
                        )
                    },
                    content = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = participant.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (participant.isAdmin) {
                                AdminBadge()
                            }
                        }
                    },
                    supportingContent = participant.supportingLabel.takeIf { it.isNotBlank() }?.let { supporting ->
                        {
                            Text(
                                text = supporting,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    trailingContent = if (removable || canChangeRole) {
                        {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (canChangeRole) {
                                    var roleMenuOpen by remember(participant.igId) {
                                        mutableStateOf(false)
                                    }
                                    Box {
                                        IconButton(
                                            onClick = { roleMenuOpen = true },
                                            enabled = !busy,
                                            shapes = IconButtonDefaults.shapes(),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.MoreVert,
                                                contentDescription = stringResource(
                                                    R.string.group_admin_change_cd,
                                                    participant.displayName,
                                                ),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = roleMenuOpen,
                                            onDismissRequest = { roleMenuOpen = false },
                                        ) {
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        stringResource(
                                                            if (participant.isAdmin) {
                                                                R.string.group_admin_demote
                                                            } else {
                                                                R.string.group_admin_promote
                                                            },
                                                        ),
                                                    )
                                                },
                                                onClick = {
                                                    roleMenuOpen = false
                                                    onRequestAdminChange(
                                                        participant,
                                                        !participant.isAdmin,
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                                if (removable) {
                                    IconButton(
                                        onClick = { onRequestRemove(participant) },
                                        enabled = !busy,
                                        shapes = IconButtonDefaults.shapes(),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PersonRemove,
                                            contentDescription = stringResource(
                                                R.string.group_remove_member_cd,
                                                participant.displayName,
                                            ),
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        null
                    },
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            SegmentedListItem(
                onClick = onRequestLeave,
                enabled = !busy,
                shapes = ListItemDefaults.segmentedShapes(index = 0, count = 1),
                colors = rowColors,
                leadingContent = {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.errorContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                },
                content = {
                    Text(
                        text = stringResource(R.string.group_leave),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                },
                supportingContent = {
                    Text(
                        text = stringResource(R.string.group_leave_supporting),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }
    }
}

/**
 * Narrows a rectangular tap target to its largest inscribed circle. The guard
 * consumes the down event outside the circle before the following clickable
 * modifier sees it, so corner taps neither open the menu nor start the ripple.
 */
private fun Modifier.circularHitTest(enabled: Boolean): Modifier = pointerInput(enabled) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = minOf(size.width, size.height) / 2f
        if ((down.position - center).getDistanceSquared() > radius * radius) {
            down.consume()
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AddMembersContent(
    conversation: Conversation,
    viewerFbid: Long,
    viewerIgId: String,
    busy: Boolean,
    errorMessage: String?,
    onDismissError: () -> Unit,
    onSearchUsers: suspend (String) -> List<SearchUser>,
    onBack: () -> Unit,
    onConfirmAdd: (List<SearchUser>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var searchState by remember { mutableStateOf<MemberSearchState>(MemberSearchState.Idle) }
    var selected by remember { mutableStateOf<List<SearchUser>>(emptyList()) }
    val searchErrorFallback = stringResource(R.string.search_error)
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            searchState = MemberSearchState.Idle
            return@LaunchedEffect
        }
        searchState = MemberSearchState.Searching
        delay(ADD_MEMBER_SEARCH_DEBOUNCE)
        searchState = try {
            MemberSearchState.Results(onSearchUsers(trimmed))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            MemberSearchState.Error(e.message?.takeIf { it.isNotBlank() } ?: searchErrorFallback)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 24.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                enabled = !busy,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.chat_back),
                )
            }
            Text(
                text = stringResource(R.string.group_add_members_title),
                style = MaterialTheme.typography.titleLargeEmphasized,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            Button(
                onClick = { onConfirmAdd(selected) },
                enabled = selected.isNotEmpty() && !busy,
                shapes = ButtonDefaults.shapes(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                if (busy) {
                    LoadingIndicator(modifier = Modifier.size(18.dp))
                } else {
                    Text(
                        text = if (selected.isEmpty()) {
                            stringResource(R.string.group_add_members_confirm)
                        } else {
                            stringResource(R.string.group_add_members_confirm_count, selected.size)
                        },
                    )
                }
            }
        }

        AnimatedVisibility(visible = errorMessage != null) {
            if (errorMessage != null) {
                SheetErrorBanner(
                    message = errorMessage,
                    onDismiss = onDismissError,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }

        TextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            enabled = !busy,
            placeholder = { Text(stringResource(R.string.search_hint)) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                )
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { query = "" }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.search_clear),
                        )
                    }
                }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            shape = CircleShape,
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        )

        AnimatedVisibility(visible = selected.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = selected,
                    key = { it.igId.ifBlank { it.fbid } },
                ) { user ->
                    InputChip(
                        selected = true,
                        onClick = {
                            if (!busy) {
                                selected = selected.filterNot { it.fbid == user.fbid }
                            }
                        },
                        label = {
                            Text(
                                text = user.displayName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(
                                    R.string.share_remove_recipient,
                                    user.displayName,
                                ),
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }
            }
        }

        when (val current = searchState) {
            MemberSearchState.Idle -> {
                Text(
                    text = stringResource(R.string.group_add_members_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp),
                )
            }

            MemberSearchState.Searching -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingIndicator()
                }
            }

            is MemberSearchState.Error -> {
                Text(
                    text = current.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                )
            }

            is MemberSearchState.Results -> {
                if (current.users.isEmpty()) {
                    Text(
                        text = stringResource(R.string.search_no_results, query.trim()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                    ) {
                        itemsIndexed(
                            items = current.users,
                            key = { _, user -> user.igId.ifBlank { user.fbid } },
                        ) { index, user ->
                            val alreadyMember = isAlreadyGroupMember(
                                candidate = user,
                                participants = conversation.participants,
                                viewerFbid = viewerFbid,
                                viewerIgId = viewerIgId,
                            )
                            val canSelect = !alreadyMember && user.igId.isNotBlank() && !busy
                            val isSelected = selected.any { it.fbid == user.fbid }
                            SegmentedListItem(
                                onClick = {
                                    if (!canSelect) return@SegmentedListItem
                                    haptic.confirm()
                                    selected = if (isSelected) {
                                        selected.filterNot { it.fbid == user.fbid }
                                    } else {
                                        selected + user
                                    }
                                },
                                enabled = canSelect,
                                shapes = ListItemDefaults.segmentedShapes(
                                    index = index,
                                    count = current.users.size,
                                ),
                                colors = ListItemDefaults.segmentedColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    supportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                leadingContent = {
                                    Avatar(
                                        initials = initialsOf(user.displayName),
                                        size = 40.dp,
                                        imageUrl = user.avatarUrl,
                                        colorSeed = user.fbid,
                                    )
                                },
                                content = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = user.displayName,
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (user.verified) {
                                            Icon(
                                                imageVector = Icons.Rounded.Verified,
                                                contentDescription = stringResource(R.string.search_verified),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                },
                                supportingContent = if (user.username.isNotBlank()) {
                                    {
                                        Text(
                                            text = "@${user.username}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                } else {
                                    null
                                },
                                trailingContent = {
                                    when {
                                        alreadyMember -> {
                                            Text(
                                                text = stringResource(R.string.group_member_already_in),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }

                                        isSelected -> {
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminBadge() {
    Surface(
        shape = RoundedCornerShape(percent = 50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = stringResource(R.string.group_admin_badge),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun SheetErrorBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.banner_dismiss),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RenameGroupDialog(
    currentTitle: String,
    busy: Boolean,
    errorMessage: String?,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(currentTitle) { mutableStateOf(currentTitle) }
    val trimmed = title.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = { Text(stringResource(R.string.group_rename_title)) },
        text = {
            Column {
                TextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    enabled = !busy,
                    placeholder = { Text(stringResource(R.string.group_rename_hint)) },
                    shape = CircleShape,
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (trimmed.isEmpty()) {
                    Text(
                        text = stringResource(R.string.group_name_required),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 16.dp, top = 6.dp),
                    )
                } else if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 16.dp, top = 6.dp),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(trimmed) },
                enabled = trimmed.isNotEmpty() && trimmed != currentTitle && !busy,
                shapes = ButtonDefaults.shapes(),
            ) {
                if (busy) {
                    LoadingIndicator(modifier = Modifier.size(18.dp))
                } else {
                    Text(stringResource(R.string.group_rename_save))
                }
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
private fun RemoveGroupPhotoDialog(
    groupName: String,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(stringResource(R.string.group_photo_remove_title)) },
        text = { Text(stringResource(R.string.group_photo_remove_body, groupName)) },
        confirmButton = {
            Button(
                enabled = !busy,
                shapes = ButtonDefaults.shapes(),
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(R.string.group_photo_remove))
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
private fun RemoveMemberDialog(
    memberName: String,
    groupName: String,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.PersonRemove,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(stringResource(R.string.group_remove_member_title, memberName)) },
        text = { Text(stringResource(R.string.group_remove_member_body, groupName)) },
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
                Text(stringResource(R.string.group_remove_member_confirm))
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
private fun LeaveGroupDialog(
    groupName: String,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val title = if (groupName.isNotBlank()) {
        stringResource(R.string.group_leave_title, groupName)
    } else {
        stringResource(R.string.group_leave_title_fallback)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(title) },
        text = { Text(stringResource(R.string.group_leave_body)) },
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
                Text(stringResource(R.string.group_leave_confirm))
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

@Preview(showBackground = true)
@Composable
private fun GroupMembersAdminPreview() {
    InstaDMTheme(darkTheme = false, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            GroupMembersContent(
                conversation = sampleGroupConversation(viewerIsAdmin = true),
                viewerName = "Alex Rivera",
                viewerAvatarUrl = "",
                busy = false,
                errorMessage = null,
                onDismissError = {},
                onAddMembersClick = {},
                onRequestRemove = {},
                onRequestLeave = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun GroupMembersNonAdminDarkPreview() {
    InstaDMTheme(darkTheme = true, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            GroupMembersContent(
                conversation = sampleGroupConversation(viewerIsAdmin = false),
                viewerName = "Alex Rivera",
                viewerAvatarUrl = "",
                busy = false,
                errorMessage = null,
                onDismissError = {},
                onAddMembersClick = {},
                onRequestRemove = {},
                onRequestLeave = {},
            )
        }
    }
}

private fun sampleGroupConversation(viewerIsAdmin: Boolean) = Conversation(
    id = "preview_group",
    contact = Contact(id = "preview_group", name = "Design crew", initials = "DC"),
    isGroup = true,
    viewerIsAdmin = viewerIsAdmin,
    participants = listOf(
        ConversationParticipant(
            fbid = 1L,
            name = "Maya Chen",
            initials = "MC",
            igId = "ig-maya",
            username = "maya.chen",
            isAdmin = true,
        ),
        ConversationParticipant(
            fbid = 2L,
            name = "Dev Patel",
            initials = "DP",
            igId = "ig-dev",
            username = "dev.patel",
        ),
        ConversationParticipant(
            fbid = 3L,
            name = "Sofia Rossi",
            initials = "SR",
            igId = "ig-sofia",
            username = "sofia.rossi",
        ),
    ),
)
