package com.goldrift.instadm.ui.inbox

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ripple
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Report
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.material3.FilterChip
import io.github.mikeyphw.instadmx.appearance.visibleInboxRows
import io.github.mikeyphw.instadmx.appearance.showPreview
import io.github.mikeyphw.instadmx.appearance.hasTrailingMetadata
import io.github.mikeyphw.instadmx.appearance.inboxHasOlderAction
import io.github.mikeyphw.instadmx.appearance.shouldAutoLoadInbox
import io.github.mikeyphw.instadmx.appearance.LocalChatAppearance
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage
import com.goldrift.instadm.R
import com.goldrift.instadm.ui.chat.BlockedUser
import com.goldrift.instadm.ui.chat.Conversation
import com.goldrift.instadm.ui.chat.ConversationOptionsSheet
import com.goldrift.instadm.ui.chat.ConversationParticipant
import com.goldrift.instadm.ui.chat.InboxFolder
import com.goldrift.instadm.ui.chat.InboxStatus
import com.goldrift.instadm.ui.chat.canToggleMute
import com.goldrift.instadm.ui.chat.formatInboxTime
import com.goldrift.instadm.ui.chat.initialsOf
import com.goldrift.instadm.ui.chat.UserPresence
import com.goldrift.instadm.ui.chat.label
import com.goldrift.instadm.ui.chat.render
import com.goldrift.instadm.ui.chat.sampleConversations
import com.goldrift.instadm.ui.chat.toPreview
import com.goldrift.instadm.ui.chat.unreadBadgeLabel
import com.goldrift.instadm.ui.components.Avatar
import com.goldrift.instadm.ui.components.ConversationAvatar
import com.goldrift.instadm.ui.components.ExpressiveStateBadge
import com.goldrift.instadm.ui.components.InlineBanner
import com.goldrift.instadm.ui.components.confirm
import com.goldrift.instadm.ui.components.longPress
import com.goldrift.instadm.ui.components.reject
import com.goldrift.instadm.ui.components.thresholdActivated
import com.goldrift.instadm.ui.theme.InstaDMTheme
import com.goldrift.instadm.ui.theme.LocalMessageBubbleColors
import com.goldrift.instadm.ui.update.UpdateDialog
import com.goldrift.instadm.update.UpdateInstaller
import com.goldrift.instadm.update.UpdateState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun InboxScreen(
    conversations: List<Conversation>,
    onConversationClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    status: InboxStatus = InboxStatus.Ready,
    errorMessage: String? = null,
    onRefresh: () -> Unit = {},
    onLogin: () -> Unit = {},
    selectedConversationId: String? = null,
    viewerName: String = "",
    viewerAvatarUrl: String = "",
    hasMoreConversations: Boolean = false,
    isLoadingMore: Boolean = false,
    moreError: Boolean = false,
    onLoadMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
    pendingUpdate: UpdateState.Available? = null,
    showUpdateBadge: Boolean = false,
    updateState: UpdateState = UpdateState.Idle,
    onUpdateSeen: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onSearch: () -> Unit = {},
    onNewChat: () -> Unit = {},
    onSettings: () -> Unit = {},
    onLogout: () -> Unit = {},
    isTyping: (String) -> Boolean = { false },
    typingParticipants: (String) -> List<ConversationParticipant> = { emptyList() },
    presenceFor: (Long) -> UserPresence? = { null },
    onDismissError: (() -> Unit)? = null,
    onViewAvatar: (String) -> Unit = {},
    onSetMuted: suspend (threadId: String, muteSeconds: Int) -> String? = { _, _ -> null },
    onSetPinned: suspend (threadId: String, pinned: Boolean) -> String? = { _, _ -> null },
    onDeleteThread: suspend (threadId: String, markAsSpam: Boolean) -> String? = { _, _ -> null },
    onBlockUser: suspend (threadId: String) -> String? = { null },
    onUnblockUser: suspend (igId: String) -> String? = { null },
    onAcceptRequest: suspend (threadId: String) -> String? = { null },
    selectedFolder: InboxFolder = InboxFolder.Inbox,
    pendingRequestCount: Int = 0,
    spamRequestCount: Int = 0,
    onSelectFolder: (InboxFolder) -> Unit = {},
    /** Space for a player bar floating over the bottom of the list. */
    listBottomInset: Dp = 0.dp,
    notes: List<InboxNote> = emptyList(),
    blockedUsers: List<BlockedUser> = emptyList(),
    notesEnabled: Boolean = false,
    onNoteClick: (InboxNote) -> Unit = {},
    onReplyNote: (InboxNote, String, () -> Unit, (String) -> Unit) -> Unit = { _, _, _, _ -> },
    onOpenNoteThread: (InboxNote) -> Unit = {},
    highlightedNoteId: String? = null,
    onConsumeHighlightedNote: () -> Unit = {},
    onCreateNote: suspend (String) -> String? = { null },
    onDeleteNote: suspend (String) -> String? = { null },
) {
    val appearance = LocalChatAppearance.current.inbox
    var unreadOnly by rememberSaveable(appearance.filterBar) { mutableStateOf(false) }
    val filtering = appearance.filterBar && unreadOnly
    val visibleConversations = visibleInboxRows(conversations, appearance.filterBar, unreadOnly) { it.hasUnread }
    val listState = key(filtering, selectedFolder) { rememberLazyListState() }
    var optionsTargetId by remember { mutableStateOf<String?>(null) }
    var showNoteComposer by remember { mutableStateOf(false) }
    var detailNote by remember { mutableStateOf<InboxNote?>(null) }
    val fabCollapseThresholdPx = with(LocalDensity.current) { 16.dp.roundToPx() }
    var fabScrollState by remember { mutableStateOf(FabScrollState()) }
    LaunchedEffect(listState, fabCollapseThresholdPx) {
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.isScrollInProgress,
            )
        }.collect { (index, offset, scrolling) ->
            fabScrollState = stepFabExpansion(
                state = fabScrollState,
                firstVisibleItemIndex = index,
                firstVisibleItemScrollOffset = offset,
                isScrollInProgress = scrolling,
                thresholdPx = fabCollapseThresholdPx,
            )
        }
    }
    val fabExpanded = conversations.isEmpty() || fabScrollState.expanded

    Scaffold(
        modifier = modifier.fillMaxSize(),
        // Matches the TopAppBar so the sheet's rounded top corners read as
        // cut into the bar instead of showing a background-colored sliver.
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (selectedFolder != InboxFolder.Inbox) {
                        IconButton(
                            onClick = { onSelectFolder(InboxFolder.Inbox) },
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.chat_back),
                            )
                        }
                    }
                },
                title = {
                    val title = when (selectedFolder) {
                        InboxFolder.Inbox -> stringResource(R.string.app_name)
                        InboxFolder.Requests -> stringResource(R.string.inbox_folder_requests)
                        InboxFolder.Spam -> stringResource(R.string.inbox_folder_spam)
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                },
                actions = {
                    IconButton(
                        onClick = onSearch,
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.inbox_search),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    AccountMenu(
                        viewerName = viewerName,
                        viewerAvatarUrl = viewerAvatarUrl,
                        onViewAvatar = onViewAvatar,
                        pendingUpdate = pendingUpdate,
                        showUpdateBadge = showUpdateBadge,
                        updateState = updateState,
                        onUpdateSeen = onUpdateSeen,
                        onInstallUpdate = onInstallUpdate,
                        selectedFolder = selectedFolder,
                        pendingRequestCount = pendingRequestCount,
                        spamRequestCount = spamRequestCount,
                        onSelectFolder = onSelectFolder,
                        blockedUsers = blockedUsers,
                        onUnblockUser = onUnblockUser,
                        onSettings = onSettings,
                        onLogout = onLogout,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        },
        floatingActionButton = {
            if (selectedFolder == InboxFolder.Inbox) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(bottom = listBottomInset + 16.dp),
                ) {
                val newChatLabel = stringResource(R.string.inbox_new_chat)
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                        TooltipAnchorPosition.Above,
                    ),
                    tooltip = {
                        if (!fabExpanded) {
                            PlainTooltip { Text(newChatLabel) }
                        }
                    },
                    state = rememberTooltipState(),
                ) {
                    SmallExtendedFloatingActionButton(
                        onClick = onNewChat,
                        expanded = fabExpanded,
                        icon = {
                            // SmallExtendedFloatingActionButton clears semantics on its text
                            // row, so the icon carries the accessibility label in both states.
                            Icon(
                                imageVector = Icons.Rounded.PersonAdd,
                                contentDescription = newChatLabel,
                            )
                        },
                        text = { Text(newChatLabel) },
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.testTag("new_chat_fab"),
                    )
                }
                }
            }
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
                .padding(innerPadding),
            shape = listTopShape,
            color = MaterialTheme.colorScheme.surface,
        ) {
            val motion = MaterialTheme.motionScheme
            val refreshing = status == InboxStatus.Loading && conversations.isNotEmpty()
            val pullState = rememberPullToRefreshState()
            val haptic = LocalHapticFeedback.current
            val currentRefreshing by rememberUpdatedState(refreshing)
            LaunchedEffect(pullState) {
                var armed = false
                snapshotFlow {
                    when {
                        currentRefreshing -> -1f
                        pullState.isAnimating -> -2f
                        else -> pullState.distanceFraction
                    }
                }.collect { raw ->
                    val step = when (raw) {
                        -1f -> stepPullRefreshThreshold(
                            armed = armed,
                            distanceFraction = 0f,
                            refreshing = true,
                        )
                        -2f -> stepPullRefreshThreshold(
                            armed = armed,
                            distanceFraction = pullState.distanceFraction,
                            refreshing = false,
                            isAnimating = true,
                        )
                        else -> stepPullRefreshThreshold(
                            armed = armed,
                            distanceFraction = raw,
                            refreshing = false,
                            isAnimating = false,
                        )
                    }
                    armed = step.armed
                    if (step.fireHaptic) haptic.thresholdActivated()
                }
            }
            ReportDrawnWhen { status != InboxStatus.Loading || conversations.isNotEmpty() }
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
                state = pullState,
                    indicator = {
                        PullToRefreshDefaults.LoadingIndicator(
                            state = pullState,
                            isRefreshing = refreshing,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    },
                ) {
                    when {
                        status == InboxStatus.Loading && conversations.isEmpty() -> {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                val loading = stringResource(R.string.app_loading)
                                LoadingIndicator(
                                    modifier = Modifier.semantics { contentDescription = loading },
                                )
                            }
                        }

                        status == InboxStatus.NoSession && conversations.isEmpty() -> {
                            InboxMessage(
                                badgeShape = MaterialShapes.Cookie7Sided.toShape(),
                                badgeIcon = Icons.Rounded.Lock,
                                badgeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                badgeIconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                                title = stringResource(R.string.inbox_no_session_title),
                                body = stringResource(R.string.inbox_no_session_body),
                                actionLabel = stringResource(R.string.inbox_login),
                                onAction = onLogin,
                            )
                        }

                        status == InboxStatus.Error && conversations.isEmpty() -> {
                            InboxMessage(
                                badgeShape = MaterialShapes.SoftBurst.toShape(),
                                badgeIcon = Icons.Rounded.CloudOff,
                                badgeContainerColor = MaterialTheme.colorScheme.errorContainer,
                                badgeIconTint = MaterialTheme.colorScheme.onErrorContainer,
                                title = stringResource(R.string.inbox_error_title),
                                body = errorMessage ?: stringResource(R.string.inbox_error_body),
                                actionLabel = stringResource(R.string.inbox_retry),
                                onAction = onRefresh,
                                secondaryActionLabel = stringResource(R.string.inbox_error_login),
                                onSecondaryAction = onLogin,
                            )
                        }

                        conversations.isEmpty() && !inboxHasOlderAction(hasMoreConversations, isLoadingMore, moreError) && !(notesEnabled && selectedFolder == InboxFolder.Inbox) -> {
                            val (emptyIcon, emptyTitle, emptyBody) = when (selectedFolder) {
                                InboxFolder.Inbox -> Triple(
                                    Icons.Rounded.Forum,
                                    stringResource(R.string.inbox_empty_title),
                                    stringResource(R.string.inbox_empty_body),
                                )
                                InboxFolder.Requests -> Triple(
                                    Icons.Rounded.MarkEmailUnread,
                                    stringResource(R.string.inbox_requests_empty_title),
                                    stringResource(R.string.inbox_requests_empty_body),
                                )
                                InboxFolder.Spam -> Triple(
                                    Icons.Rounded.Report,
                                    stringResource(R.string.inbox_spam_empty_title),
                                    stringResource(R.string.inbox_spam_empty_body),
                                )
                            }
                            InboxMessage(
                                badgeShape = MaterialShapes.Clover4Leaf.toShape(),
                                badgeIcon = emptyIcon,
                                badgeContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                badgeIconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                                title = emptyTitle,
                                body = emptyBody,
                                actionLabel = stringResource(R.string.inbox_retry),
                                onAction = onRefresh,
                            )
                        }

                        else -> Column(Modifier.fillMaxSize()) {
                        var lastErrorMessage by remember { mutableStateOf(errorMessage) }
                        if (errorMessage != null && errorMessage != lastErrorMessage) {
                            SideEffect { lastErrorMessage = errorMessage }
                        }
                        AnimatedVisibility(
                            visible = errorMessage != null,
                            enter = expandVertically(motion.defaultSpatialSpec()) +
                                fadeIn(motion.defaultEffectsSpec()),
                            exit = shrinkVertically(motion.defaultSpatialSpec()) +
                                fadeOut(motion.defaultEffectsSpec()),
                        ) {
                            val message =
                                errorMessage ?: lastErrorMessage ?: return@AnimatedVisibility
                            InlineBanner(
                                text = message,
                                icon = Icons.Rounded.ErrorOutline,
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                actionLabel = stringResource(R.string.inbox_retry),
                                onAction = onRefresh,
                                onDismiss = onDismissError,
                            )
                        }
                        AnimatedVisibility(
                            visible = notesEnabled &&
                                fabScrollState.expanded &&
                                selectedFolder == InboxFolder.Inbox,
                            enter = expandVertically(motion.defaultSpatialSpec()) +
                                fadeIn(motion.defaultEffectsSpec()),
                            exit = shrinkVertically(motion.defaultSpatialSpec()) +
                                fadeOut(motion.defaultEffectsSpec()),
                        ) {
                            NotesTrayRow(
                                notes = notes,
                                viewerName = viewerName,
                                viewerAvatarUrl = viewerAvatarUrl,
                                onNoteClick = { note -> detailNote = note },
                                onAddOwnNote = { showNoteComposer = true },
                                highlightedId = highlightedNoteId,
                                onHighlightConsumed = onConsumeHighlightedNote,
                                modifier = Modifier.testTag("notes_tray"),
                            )
                        }
                        if (appearance.filterBar) {
                            InboxFilterBar(unreadOnly = unreadOnly, onChange = { unreadOnly = it })
                        }
                        val navBarBottom = WindowInsets.navigationBars
                            .asPaddingValues()
                            .calculateBottomPadding()
                        // Ask for the next page once the oldest rows are on
                        // screen, so scrolling to the bottom keeps going.
                        val loadMoreNow by remember(
                            listState,
                            hasMoreConversations,
                            isLoadingMore,
                            moreError,
                            filtering,
                            status,
                        ) {
                            derivedStateOf {
                                val info = listState.layoutInfo
                                shouldAutoLoadInbox(filtering, hasMoreConversations, isLoadingMore, moreError,
                                    status == InboxStatus.Loading, info.visibleItemsInfo.lastOrNull()?.index, info.totalItemsCount)
                            }
                        }
                        LaunchedEffect(loadMoreNow, conversations.size) {
                            if (loadMoreNow) onLoadMore()
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().testTag("inbox_list"),
                            contentPadding = PaddingValues(
                                top = 8.dp,
                                bottom = navBarBottom + 8.dp + listBottomInset,
                            ),
                        ) {
                            items(
                                items = visibleConversations,
                                key = { it.id },
                                contentType = { "conversation" },
                            ) { conversation ->
                                ConversationRow(
                                    conversation = conversation,
                                    selected = conversation.id == selectedConversationId,
                                    typing = isTyping(conversation.id),
                                    typingSenders = typingParticipants(conversation.id),
                                    online = !conversation.isGroup &&
                                        conversation.participants.firstOrNull()?.fbid?.let { presenceFor(it)?.isActive } == true,
                                    onClick = { onConversationClick(conversation.id) },
                                    onLongClick = { optionsTargetId = conversation.id },
                                    onViewAvatar = onViewAvatar,
                                    modifier = Modifier.animateItem(),
                                )
                            }
                            if (filtering && visibleConversations.isEmpty()) {
                                item(key = "filtered-empty") {
                                    Text(stringResource(R.string.idmx_inbox_no_loaded_unread), modifier = Modifier.padding(16.dp))
                                }
                            }
                            if (inboxHasOlderAction(hasMoreConversations, isLoadingMore, moreError)) {
                                item(
                                    key = "older",
                                    contentType = "footer",
                                ) {
                                    OlderConversationsFooter(
                                        isLoading = isLoadingMore,
                                        hasError = moreError,
                                        onRetry = onRetryMore,
                                        onLoadMore = onLoadMore,
                                        enabled = status != InboxStatus.Loading,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    detailNote?.let { note ->
        NoteDetailSheet(
            note = note,
            onSendReply = onReplyNote,
            onReplySent = {
                detailNote = null
                onOpenNoteThread(note)
            },
            onEditOwn = {
                detailNote = null
                showNoteComposer = true
            },
            onDismiss = { detailNote = null },
        )
    }

    if (showNoteComposer && notesEnabled) {
        NoteComposerSheet(
            ownNote = notes.firstOrNull { it.isViewer },
            viewerName = viewerName,
            viewerAvatarUrl = viewerAvatarUrl,
            onCreateNote = onCreateNote,
            onDeleteNote = onDeleteNote,
            onDismiss = { showNoteComposer = false },
        )
    }

    val optionsTarget = optionsTargetId?.let { id -> conversations.firstOrNull { it.id == id } }
    if (optionsTarget != null) {
        ConversationOptionsSheet(
            conversation = optionsTarget,
            onSetPinned = { pinned -> onSetPinned(optionsTarget.id, pinned) },
            onSetMuted = { seconds -> onSetMuted(optionsTarget.id, seconds) },
            onDeleteThread = { markAsSpam -> onDeleteThread(optionsTarget.id, markAsSpam) },
            onBlockUser = { onBlockUser(optionsTarget.id) },
            onAcceptRequest = { onAcceptRequest(optionsTarget.id) },
            onDismiss = { optionsTargetId = null },
        )
    }
}

@Composable
internal fun InboxFilterBar(unreadOnly: Boolean, onChange: (Boolean) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !unreadOnly, onClick = { onChange(false) }, label = { Text(stringResource(R.string.idmx_inbox_all)) })
        FilterChip(selected = unreadOnly, onClick = { onChange(true) }, label = { Text(stringResource(R.string.idmx_inbox_unread)) })
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OlderConversationsFooter(
    isLoading: Boolean,
    hasError: Boolean,
    onRetry: () -> Unit,
    onLoadMore: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            hasError -> TextButton(onClick = onRetry, enabled = enabled) {
                Text(stringResource(R.string.inbox_retry))
            }

            isLoading -> {
                val description = stringResource(R.string.inbox_loading_older)
                LoadingIndicator(
                    modifier = Modifier
                        .size(28.dp)
                        .semantics { contentDescription = description },
                )
            }
            onLoadMore != null -> TextButton(onClick = onLoadMore, enabled = enabled) {
                Text(stringResource(R.string.idmx_inbox_load_older))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun InboxMessage(
    badgeShape: Shape,
    badgeIcon: ImageVector,
    badgeContainerColor: Color,
    badgeIconTint: Color,
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
    secondaryActionLabel: String? = null,
    onSecondaryAction: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        ExpressiveStateBadge(
            shape = badgeShape,
            icon = badgeIcon,
            containerColor = badgeContainerColor,
            iconTint = badgeIconTint,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onAction, shapes = ButtonDefaults.shapes()) {
            Text(actionLabel)
        }
        if (secondaryActionLabel != null) {
            TextButton(onClick = onSecondaryAction, shapes = ButtonDefaults.shapes()) {
                Text(secondaryActionLabel)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ConversationRow(
    conversation: Conversation,
    selected: Boolean,
    typing: Boolean,
    typingSenders: List<ConversationParticipant>,
    online: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    interactive: Boolean = true,
    onViewAvatar: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val appearance = LocalChatAppearance.current.inbox
    val lastMessage = conversation.messages.lastOrNull()
    val resources = LocalContext.current.resources
    val preview = ((lastMessage?.toPreview() ?: conversation.preview)
        .label(conversation.isGroup)
        ?.render { id, args -> resources.getString(id, *args.toTypedArray()) })
        ?: stringResource(R.string.inbox_tap_to_open)
    val typingText = when {
        !typing -> null
        !conversation.isGroup || typingSenders.isEmpty() -> stringResource(R.string.chat_typing)
        typingSenders.size == 1 -> stringResource(
            R.string.chat_typing_named,
            typingSenders.first().displayName,
        )
        else -> stringResource(
            R.string.chat_typing_and_others,
            typingSenders.first().displayName,
        )
    }
    val timestamp = if (appearance.timestamps) {
        lastMessage?.timestamp?.takeIf { it.isNotBlank() } ?: formatInboxTime(conversation.lastActivityMs)
    } else ""
    // Unread rows use the same bold-name, accent-time, badge treatment as the
    // other messengers people already read, so the contrast alone says "new".
    val unread = conversation.hasUnread
    val motion = MaterialTheme.motionScheme
    val rowShape = RoundedCornerShape(20.dp)

    val haptic = LocalHapticFeedback.current
    val photoLabel = stringResource(R.string.profile_contact_photo, conversation.contact.name)
    val optionsLabel = stringResource(R.string.inbox_conversation_options)
    val viewAvatar = { onViewAvatar(conversation.contact.avatarUrl) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("conversation_row")
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(rowShape)
            .then(
                if (selected) {
                    Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
                } else {
                    Modifier
                },
            )
            .then(if (interactive) Modifier
                .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClickLabel = if (conversation.canToggleMute()) optionsLabel else null,
                onLongClick = if (conversation.canToggleMute()) {
                    {
                        haptic.longPress()
                        onLongClick()
                    }
                } else {
                    null
                },
            ) else Modifier)
            .semantics { this.selected = selected }
            .heightIn(min = appearance.density.minHeightDp.dp)
            .padding(horizontal = 8.dp, vertical = appearance.density.verticalPaddingDp.dp),
        verticalAlignment = if (appearance.previews || typing) Alignment.Top else Alignment.CenterVertically,
    ) {
        if (appearance.avatars) {
            Box(
                modifier = Modifier
                    .size(appearance.density.avatarDp.dp)
                    .clip(CircleShape)
                    .then(if (interactive) Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.profile_view_avatar),
                        onClick = viewAvatar,
                    ) else Modifier)
                    .semantics { contentDescription = photoLabel },
            ) {
                ConversationAvatar(
                    contact = conversation.contact,
                    isGroup = conversation.isGroup,
                    participants = conversation.participants,
                    size = appearance.density.avatarDp.dp,
                    online = online,
                )
            }
            Spacer(Modifier.width(appearance.density.gapDp.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = conversation.contact.name,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (appearance.showPreview(typing)) {
                Spacer(Modifier.height(2.dp))
                AnimatedContent(
                    targetState = (typingText ?: preview) to (typingText != null),
                    transitionSpec = {
                        fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
                    },
                    label = "conversation_preview",
                ) { (lineText, isTypingLine) ->
                    Text(
                        text = lineText,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = if (isTypingLine || unread) FontWeight.Medium else null,
                        ),
                        color = when {
                            selected -> MaterialTheme.colorScheme.onSecondaryContainer
                            isTypingLine -> MaterialTheme.colorScheme.primary
                            unread -> MaterialTheme.colorScheme.onSurface
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (appearance.hasTrailingMetadata(unread, timestamp) || conversation.isPinned || conversation.isMuted) {
            Spacer(Modifier.width(12.dp))
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.padding(top = 2.dp),
            ) {
                if (appearance.timestamps && timestamp.isNotBlank()) Text(
                    text = timestamp,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (unread) FontWeight.SemiBold else null,
                    ),
                    color = when {
                        selected -> MaterialTheme.colorScheme.onSecondaryContainer
                        unread -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (conversation.isPinned || conversation.isMuted || unread) {
                    if (appearance.timestamps && timestamp.isNotBlank()) Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (conversation.isPinned) Icon(Icons.Rounded.PushPin,
                            contentDescription = stringResource(R.string.inbox_pinned_cd), modifier = Modifier.size(16.dp))
                        if (conversation.isMuted) Icon(Icons.Rounded.NotificationsOff,
                            contentDescription = stringResource(R.string.inbox_muted_cd), modifier = Modifier.size(16.dp))
                        if (unread) {
                            if (conversation.unreadCount > 0) UnreadBadge(conversation.unreadCount, muted = conversation.isMuted)
                            else UnreadDot(muted = conversation.isMuted)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Profile picture in the top bar. Tapping it opens the account sheet: a
 * signed-in header that identifies the account, then grouped action rows.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AccountMenu(
    viewerName: String,
    viewerAvatarUrl: String,
    onViewAvatar: (String) -> Unit,
    pendingUpdate: UpdateState.Available?,
    showUpdateBadge: Boolean,
    updateState: UpdateState,
    onUpdateSeen: () -> Unit,
    onInstallUpdate: () -> Unit,
    selectedFolder: InboxFolder,
    pendingRequestCount: Int,
    spamRequestCount: Int,
    onSelectFolder: (InboxFolder) -> Unit,
    blockedUsers: List<BlockedUser> = emptyList(),
    onUnblockUser: suspend (String) -> String? = { null },
    onSettings: () -> Unit,
    onLogout: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var showBlockedUsers by remember { mutableStateOf(false) }
    var updateDialog by remember { mutableStateOf<UpdateState.Available?>(null) }
    IconButton(
        onClick = {
            onUpdateSeen()
            expanded = true
        },
        shapes = IconButtonDefaults.shapes(),
        modifier = Modifier.padding(end = 8.dp),
    ) {
        BadgedBox(
            badge = {
                if (showUpdateBadge) {
                    val description = stringResource(R.string.inbox_update_badge)
                    // Inset from the icon button's own corner: its circular clip
                    // cuts a badge that sits further out.
                    Badge(
                        modifier = Modifier
                            .offset(x = (-2).dp, y = 2.dp)
                            .semantics {
                                contentDescription = description
                                liveRegion = LiveRegionMode.Polite
                            },
                    )
                }
            },
        ) {
            if (viewerAvatarUrl.isBlank() && viewerName.isBlank()) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = stringResource(R.string.inbox_profile_photo),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                Avatar(
                    initials = initialsOf(viewerName),
                    size = 32.dp,
                    imageUrl = viewerAvatarUrl,
                    contentDescription = stringResource(R.string.inbox_profile_photo),
                    colorSeed = viewerName,
                )
            }
        }
    }
    if (expanded) {
        ModalBottomSheet(onDismissRequest = { expanded = false }) {
            AccountSheetContent(
                viewerName = viewerName,
                viewerAvatarUrl = viewerAvatarUrl,
                onViewAvatar = onViewAvatar,
                pendingUpdate = pendingUpdate,
                selectedFolder = selectedFolder,
                pendingRequestCount = pendingRequestCount,
                spamRequestCount = spamRequestCount,
                blockedUserCount = blockedUsers.size,
                onSelectFolder = { folder ->
                    expanded = false
                    onSelectFolder(folder)
                },
                onBlockedUsers = {
                    expanded = false
                    showBlockedUsers = true
                },
                onUpdate = {
                    expanded = false
                    updateDialog = pendingUpdate
                },
                onSettings = {
                    expanded = false
                    onSettings()
                },
                onLogout = {
                    expanded = false
                    onLogout()
                },
            )
        }
    }

    if (showBlockedUsers) {
        BlockedUsersSheet(
            blockedUsers = blockedUsers,
            onUnblockUser = onUnblockUser,
            onDismiss = { showBlockedUsers = false },
        )
    }

    updateDialog?.let { available ->
        val context = LocalContext.current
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
        UpdateDialog(
            update = available.update,
            apk = available.apk,
            state = updateState,
            canInstall = canInstall,
            onInstall = onInstallUpdate,
            onOpenInstallPermission = { UpdateInstaller.openInstallPermission(context) },
            onDismiss = { updateDialog = null },
        )
    }
}

/** Sheet body: who is signed in, then the grouped account actions. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AccountSheetContent(
    viewerName: String,
    viewerAvatarUrl: String,
    onViewAvatar: (String) -> Unit,
    pendingUpdate: UpdateState.Available?,
    selectedFolder: InboxFolder,
    pendingRequestCount: Int,
    spamRequestCount: Int,
    blockedUserCount: Int,
    onSelectFolder: (InboxFolder) -> Unit,
    onBlockedUsers: () -> Unit,
    onUpdate: () -> Unit,
    onSettings: () -> Unit,
    onLogout: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 24.dp),
    ) {
        val haptic = LocalHapticFeedback.current
        val photoLabel = stringResource(
            R.string.profile_contact_photo,
            viewerName.ifBlank { stringResource(R.string.account_default_name) },
        )
        val viewAvatar = { onViewAvatar(viewerAvatarUrl) }
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.profile_view_avatar),
                        onClick = viewAvatar,
                    )
                    .semantics { contentDescription = photoLabel },
            ) {
                Avatar(
                    initials = initialsOf(viewerName),
                    size = 48.dp,
                    imageUrl = viewerAvatarUrl,
                    colorSeed = viewerName,
                )
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(
                    text = viewerName.ifBlank {
                        stringResource(R.string.account_default_name)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.account_signed_in),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        val requestsLabel = if (pendingRequestCount > 0) {
            stringResource(
                R.string.inbox_folder_with_count,
                stringResource(R.string.inbox_folder_requests),
                pendingRequestCount,
            )
        } else {
            stringResource(R.string.inbox_folder_requests)
        }
        val spamLabel = if (spamRequestCount > 0) {
            stringResource(
                R.string.inbox_folder_with_count,
                stringResource(R.string.inbox_folder_spam),
                spamRequestCount,
            )
        } else {
            stringResource(R.string.inbox_folder_spam)
        }
        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            AccountAction(
                icon = Icons.Rounded.MarkEmailUnread,
                label = requestsLabel,
                supporting = stringResource(R.string.account_requests_supporting),
                iconContainerColor = if (selectedFolder == InboxFolder.Requests || pendingRequestCount > 0) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                iconContentColor = if (selectedFolder == InboxFolder.Requests || pendingRequestCount > 0) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                shapes = ListItemDefaults.segmentedShapes(index = 0, count = 3),
                onClick = { onSelectFolder(InboxFolder.Requests) },
            )
            AccountAction(
                icon = Icons.Rounded.Report,
                label = spamLabel,
                supporting = stringResource(R.string.account_spam_supporting),
                iconContainerColor = if (selectedFolder == InboxFolder.Spam) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                iconContentColor = if (selectedFolder == InboxFolder.Spam) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                shapes = ListItemDefaults.segmentedShapes(index = 1, count = 3),
                onClick = { onSelectFolder(InboxFolder.Spam) },
            )
            AccountAction(
                icon = Icons.Rounded.Block,
                label = stringResource(R.string.account_blocked_users),
                supporting = if (blockedUserCount > 0) {
                    stringResource(R.string.account_blocked_users_count, blockedUserCount)
                } else {
                    stringResource(R.string.account_blocked_users_supporting)
                },
                iconContainerColor = if (blockedUserCount > 0) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                iconContentColor = if (blockedUserCount > 0) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                shapes = ListItemDefaults.segmentedShapes(index = 2, count = 3),
                onClick = onBlockedUsers,
            )
        }
        Spacer(Modifier.height(12.dp))
        val actionCount = if (pendingUpdate != null) 3 else 2
        var actionIndex = 0
        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            if (pendingUpdate != null) {
                AccountAction(
                    icon = Icons.Rounded.SystemUpdate,
                    label = stringResource(
                        R.string.account_update,
                        pendingUpdate.update.version,
                    ),
                    supporting = stringResource(R.string.account_update_supporting),
                    iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shapes = ListItemDefaults.segmentedShapes(
                        index = actionIndex++,
                        count = actionCount,
                    ),
                    onClick = onUpdate,
                )
            }
            AccountAction(
                icon = Icons.Rounded.Settings,
                label = stringResource(R.string.account_settings),
                supporting = stringResource(R.string.account_settings_supporting),
                iconContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                iconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                shapes = ListItemDefaults.segmentedShapes(
                    index = actionIndex++,
                    count = actionCount,
                ),
                onClick = onSettings,
            )
            AccountAction(
                icon = Icons.AutoMirrored.Rounded.Logout,
                label = stringResource(R.string.account_logout),
                supporting = stringResource(R.string.account_logout_supporting),
                iconContainerColor = MaterialTheme.colorScheme.errorContainer,
                iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
                shapes = ListItemDefaults.segmentedShapes(
                    index = actionIndex,
                    count = actionCount,
                ),
                onClick = {
                    haptic.confirm()
                    onLogout()
                },
            )
        }
    }
}

/** One grouped action row: start icon, title, and a consequence line. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AccountAction(
    icon: ImageVector,
    label: String,
    supporting: String,
    iconContainerColor: Color,
    iconContentColor: Color,
    shapes: ListItemShapes,
    onClick: () -> Unit,
) {
    SegmentedListItem(
        onClick = onClick,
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
            Text(text = label, style = MaterialTheme.typography.titleMedium)
        },
    )
}

/** The WhatsApp-style count badge: accent circle, count capped at "99+". */
@Composable
private fun UnreadBadge(
    count: Int,
    muted: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val description = pluralStringResource(R.plurals.inbox_unread_messages, count, count)
    val motion = MaterialTheme.motionScheme
    val containerColor = if (muted) {
        MaterialTheme.colorScheme.surfaceContainerHighest
    } else {
        MaterialTheme.colorScheme.primary
    }
    val contentColor = if (muted) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onPrimary
    }
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
            .clip(CircleShape)
            .background(containerColor)
            .clearAndSetSemantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = count,
            transitionSpec = {
                val enter = fadeIn(motion.fastEffectsSpec()) +
                    scaleIn(motion.fastSpatialSpec(), initialScale = 0.8f)
                val exit = fadeOut(motion.fastEffectsSpec()) +
                    scaleOut(motion.fastSpatialSpec(), targetScale = 0.8f)
                enter togetherWith exit
            },
            // Counts past the cap all read "99+", so only a change in digits
            // replays the swap.
            contentKey = { unreadBadgeLabel(it) },
            label = "unreadBadgeCount",
        ) { value ->
            Text(
                text = unreadBadgeLabel(value),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = contentColor,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** Marks a thread the user flagged as unread when no newer message is cached. */
@Composable
private fun UnreadDot(
    muted: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.inbox_unread)
    Box(
        modifier = modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(
                if (muted) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
            .clearAndSetSemantics { contentDescription = description },
    )
}

internal data class FabScrollState(
    val expanded: Boolean = true,
    val anchorIndex: Int = 0,
    val anchorOffset: Int = 0,
)

/**
 * Collapses the inbox extended FAB to its icon when scrolling down past
 * [thresholdPx], and expands it again on upward scroll or at the top.
 * Idle position shifts (e.g. live inbox reorders) move the anchor without
 * flipping visibility.
 */
internal fun stepFabExpansion(
    state: FabScrollState,
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    isScrollInProgress: Boolean,
    thresholdPx: Int,
): FabScrollState {
    val index = firstVisibleItemIndex.coerceAtLeast(0)
    val offset = firstVisibleItemScrollOffset.coerceAtLeast(0)
    val threshold = thresholdPx.coerceAtLeast(0)

    if (index == 0 && offset == 0) {
        return FabScrollState(expanded = true, anchorIndex = 0, anchorOffset = 0)
    }
    if (!isScrollInProgress) {
        return state.copy(anchorIndex = index, anchorOffset = offset)
    }

    val movedDown = index > state.anchorIndex ||
        (index == state.anchorIndex && offset > state.anchorOffset)
    val movedUp = index < state.anchorIndex ||
        (index == state.anchorIndex && offset < state.anchorOffset)

    return if (state.expanded) {
        when {
            movedUp -> state.copy(anchorIndex = index, anchorOffset = offset)
            index > state.anchorIndex || offset - state.anchorOffset >= threshold ->
                FabScrollState(expanded = false, anchorIndex = index, anchorOffset = offset)
            else -> state
        }
    } else {
        when {
            movedDown -> state.copy(anchorIndex = index, anchorOffset = offset)
            index < state.anchorIndex || state.anchorOffset - offset >= threshold ->
                FabScrollState(expanded = true, anchorIndex = index, anchorOffset = offset)
            else -> state
        }
    }
}

internal data class PullThresholdStep(
    val armed: Boolean,
    val fireHaptic: Boolean,
)

/**
 * Hysteresis around pull-to-refresh's release threshold so boundary jitter
 * and post-refresh settle animations only emit one haptic per pull.
 */
internal fun stepPullRefreshThreshold(
    armed: Boolean,
    distanceFraction: Float,
    refreshing: Boolean,
    isAnimating: Boolean = false,
    triggerFraction: Float = 1f,
    resetFraction: Float = 0.85f,
): PullThresholdStep {
    if (refreshing) return PullThresholdStep(armed = true, fireHaptic = false)
    if (distanceFraction.isNaN()) return PullThresholdStep(armed = armed, fireHaptic = false)
    if (isAnimating) {
        return PullThresholdStep(
            armed = armed && distanceFraction > resetFraction,
            fireHaptic = false,
        )
    }
    return when {
        !armed && distanceFraction >= triggerFraction ->
            PullThresholdStep(armed = true, fireHaptic = true)
        armed && distanceFraction <= resetFraction ->
            PullThresholdStep(armed = false, fireHaptic = false)
        else -> PullThresholdStep(armed = armed, fireHaptic = false)
    }
}

@Composable
private fun NotesTrayRow(
    notes: List<InboxNote>,
    viewerName: String,
    viewerAvatarUrl: String,
    onNoteClick: (InboxNote) -> Unit,
    onAddOwnNote: () -> Unit,
    modifier: Modifier = Modifier,
    highlightedId: String? = null,
    onHighlightConsumed: () -> Unit = {},
) {
    val ownNote = notes.firstOrNull { it.isViewer }
    val rowState = rememberLazyListState()
    val highlightIndex = highlightedId?.let { id ->
        if (ownNote?.trayItemId == id) {
            0
        } else {
            notes.filterNot { it.isViewer }.indexOfFirst { it.trayItemId == id }
                .takeIf { it >= 0 }?.plus(1)
        }
    }
    LaunchedEffect(highlightIndex) {
        if (highlightIndex != null) {
            rowState.scrollToItem(highlightIndex)
            delay(2_000)
            onHighlightConsumed()
        }
    }
    LazyRow(
        state = rowState,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 2.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "own-note", contentType = "own-note") {
            NoteTrayCell(
                label = viewerName.trim().ifBlank { stringResource(R.string.notes_yours) },
                avatarUrl = viewerAvatarUrl,
                bubbleText = ownNote?.text?.trim().orEmpty().ifBlank {
                    ownNote?.music?.title.orEmpty()
                }.ifBlank { stringResource(R.string.notes_add_yours) },
                music = ownNote?.music,
                showAddBadge = ownNote == null,
                highlighted = highlightedId != null && highlightedId == ownNote?.trayItemId,
                onClick = onAddOwnNote,
                contentDescription = stringResource(
                    if (ownNote == null) R.string.notes_add_yours else R.string.notes_yours,
                ),
            )
        }
        items(
            items = notes.filterNot { it.isViewer },
            key = { it.trayItemId },
            contentType = { "note" },
        ) { note ->
            val name = note.authorDisplayName
            NoteTrayCell(
                label = name,
                avatarUrl = note.authorAvatarUrl,
                bubbleText = note.text.trim().ifBlank { note.music?.title.orEmpty() },
                music = note.music,
                showAddBadge = false,
                highlighted = highlightedId == note.trayItemId,
                onClick = { onNoteClick(note) },
                contentDescription = if (note.music != null) {
                    stringResource(R.string.notes_music_note, name, note.music.title)
                } else {
                    stringResource(R.string.notes_open_chat, name)
                },
            )
        }
    }
}

@Composable
private fun NoteTrayCell(
    label: String,
    avatarUrl: String,
    bubbleText: String,
    music: NoteMusic?,
    showAddBadge: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
    highlighted: Boolean = false,
) {
    Column(
        modifier = Modifier
            .width(76.dp)
            .clip(RoundedCornerShape(20.dp))
            .then(
                if (highlighted) {
                    Modifier.background(MaterialTheme.colorScheme.primaryContainer)
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.Button, onClickLabel = contentDescription, onClick = onClick)
            .semantics { this.contentDescription = contentDescription }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(Modifier.align(Alignment.BottomCenter)) {
                Avatar(
                    initials = initialsOf(label),
                    size = 52.dp,
                    imageUrl = avatarUrl,
                    colorSeed = label,
                )
                if (showAddBadge) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 2.dp, y = 2.dp)
                            .size(20.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 28.dp)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (music != null && bubbleText.isNotBlank()) {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = bubbleText,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NoteDetailSheet(
    note: InboxNote,
    onSendReply: (InboxNote, String, () -> Unit, (String) -> Unit) -> Unit,
    onReplySent: () -> Unit,
    onEditOwn: () -> Unit,
    onDismiss: () -> Unit,
) {
    val name = note.authorDisplayName.ifBlank { stringResource(R.string.notes_yours) }
    val text = note.text.trim()
    val music = note.music
    val bubbles = LocalMessageBubbleColors.current
    val motion = MaterialTheme.motionScheme
    val haptic = LocalHapticFeedback.current
    var replyText by rememberSaveable(note.trayItemId) { mutableStateOf("") }
    var replyBusy by remember { mutableStateOf(false) }
    var replyError by remember { mutableStateOf<String?>(null) }
    val subtitle = buildList {
        if (note.authorUsername.isNotBlank() && note.authorUsername != name) {
            add("@" + note.authorUsername)
        }
        if (note.createdAtMs > 0) {
            add(formatInboxTime(note.createdAtMs))
        }
    }.joinToString(" · ")

    ModalBottomSheet(
        onDismissRequest = { if (!replyBusy) onDismiss() },
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Avatar(
                    initials = initialsOf(name),
                    size = 44.dp,
                    imageUrl = note.authorAvatarUrl,
                    colorSeed = name,
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (text.isNotEmpty() || music != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (text.isNotEmpty()) {
                            val largeEmoji = note.isEmojiOnly || text.length <= 4
                            Text(
                                text = text,
                                style = when {
                                    largeEmoji -> MaterialTheme.typography.displaySmall
                                    text.length <= 60 -> MaterialTheme.typography.titleLarge
                                    else -> MaterialTheme.typography.bodyLarge
                                },
                                textAlign = if (largeEmoji) TextAlign.Center else TextAlign.Start,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (music != null) {
                            val musicRow: @Composable () -> Unit = {
                                NoteMusicRow(
                                    music = music,
                                    modifier = if (text.isNotEmpty()) {
                                        Modifier.padding(12.dp)
                                    } else {
                                        Modifier
                                    },
                                )
                            }
                            if (text.isNotEmpty()) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                ) {
                                    musicRow()
                                }
                            } else {
                                musicRow()
                            }
                        }
                    }
                }
            }

            if (note.isViewer) {
                Button(
                    onClick = onEditOwn,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.notes_edit))
                }
            } else if (note.authorIgId.isNotBlank()) {
                AnimatedVisibility(
                    visible = replyError != null,
                    enter = expandVertically(motion.defaultSpatialSpec()) +
                        fadeIn(motion.defaultEffectsSpec()),
                    exit = shrinkVertically(motion.defaultSpatialSpec()) +
                        fadeOut(motion.defaultEffectsSpec()),
                ) {
                    NoteSheetErrorPill(message = replyError.orEmpty())
                }
                val sendReply = {
                    if (replyText.isNotBlank() && !replyBusy) {
                        replyBusy = true
                        replyError = null
                        onSendReply(
                            note,
                            replyText,
                            {
                                haptic.confirm()
                                onReplySent()
                            },
                        ) { message ->
                            replyBusy = false
                            replyError = message
                            haptic.reject()
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            BasicTextField(
                                value = replyText,
                                onValueChange = { replyText = it; replyError = null },
                                enabled = !replyBusy,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Sentences,
                                    imeAction = ImeAction.Send,
                                ),
                                keyboardActions = KeyboardActions(onSend = { sendReply() }),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth(),
                                decorationBox = { innerTextField ->
                                    if (replyText.isEmpty()) {
                                        Text(
                                            text = stringResource(
                                                R.string.notes_reply_hint,
                                                name,
                                            ),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    innerTextField()
                                },
                            )
                        }
                    }
                    FilledIconButton(
                        onClick = sendReply,
                        enabled = replyText.isNotBlank() && !replyBusy,
                        shapes = IconButtonDefaults.shapes(),
                        modifier = Modifier.size(48.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = bubbles.composerAccent,
                            contentColor = bubbles.onComposerAccent,
                        ),
                    ) {
                        if (replyBusy) {
                            LoadingIndicator(
                                modifier = Modifier.size(20.dp),
                                color = bubbles.onComposerAccent,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.chat_send),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteMusicRow(
    music: NoteMusic,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (music.coverArtworkUrl.isNotBlank()) {
                AsyncImage(
                    model = music.coverArtworkUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = music.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (music.isExplicit) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Text(
                            text = "E",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            if (music.artist.isNotBlank()) {
                Text(
                    text = music.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun NoteSheetErrorPill(message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private enum class NoteComposerAction { Share, Delete }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NoteComposerSheet(
    ownNote: InboxNote?,
    viewerName: String,
    viewerAvatarUrl: String,
    onCreateNote: suspend (String) -> String?,
    onDeleteNote: suspend (String) -> String?,
    onDismiss: () -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val haptic = LocalHapticFeedback.current
    val displayViewerName = viewerName.trim().ifBlank { stringResource(R.string.notes_yours) }
    var text by rememberSaveable(ownNote?.trayItemId) {
        mutableStateOf(ownNote?.text.orEmpty())
    }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingAction by remember { mutableStateOf<NoteComposerAction?>(null) }
    val busy = pendingAction != null
    val scope = rememberCoroutineScope()

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Avatar(
                    initials = initialsOf(displayViewerName),
                    size = 44.dp,
                    imageUrl = viewerAvatarUrl,
                    colorSeed = displayViewerName,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (ownNote != null) R.string.notes_yours else R.string.notes_share_title,
                        ),
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Group,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = stringResource(R.string.notes_audience),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    contentAlignment = Alignment.TopStart,
                ) {
                    BasicTextField(
                        value = text,
                        onValueChange = { text = it; error = null },
                        enabled = !busy,
                        textStyle = MaterialTheme.typography.titleMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { innerTextField ->
                            if (text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.notes_hint),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            innerTextField()
                        },
                    )
                }
            }

            AnimatedVisibility(
                visible = error != null,
                enter = expandVertically(motion.defaultSpatialSpec()) +
                    fadeIn(motion.defaultEffectsSpec()),
                exit = shrinkVertically(motion.defaultSpatialSpec()) +
                    fadeOut(motion.defaultEffectsSpec()),
            ) {
                NoteSheetErrorPill(message = error.orEmpty())
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (ownNote != null) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                pendingAction = NoteComposerAction.Delete
                                error = null
                                val failure = onDeleteNote(ownNote.trayItemId)
                                pendingAction = null
                                if (failure == null) {
                                    haptic.confirm()
                                    onDismiss()
                                } else {
                                    haptic.reject()
                                    error = failure
                                }
                            }
                        },
                        enabled = !busy,
                        shapes = ButtonDefaults.shapes(),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        if (pendingAction == NoteComposerAction.Delete) {
                            LoadingIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.notes_delete))
                        }
                    }
                }
                Button(
                    onClick = {
                        scope.launch {
                            pendingAction = NoteComposerAction.Share
                            error = null
                            val failure = onCreateNote(text)
                            pendingAction = null
                            if (failure == null) {
                                haptic.confirm()
                                onDismiss()
                            } else {
                                haptic.reject()
                                error = failure
                            }
                        }
                    },
                    enabled = text.isNotBlank() && !busy,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    if (pendingAction == NoteComposerAction.Share) {
                        LoadingIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(stringResource(R.string.notes_share))
                    }
                }
            }
        }
    }
}

@Preview(name = "Inbox light", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun InboxLightPreview() {
    InstaDMTheme(darkTheme = false, dynamicColor = false) {
        InboxScreen(
            conversations = sampleConversations(),
            onConversationClick = {},
            viewerName = "Alex Rivera",
            notesEnabled = true,
            notes = listOf(
                InboxNote(
                    trayItemId = "preview-own",
                    text = "Preview note",
                    isViewer = true,
                    authorName = "Alex Rivera",
                ),
                InboxNote(
                    trayItemId = "preview-maya",
                    text = "Maya note",
                    authorName = "Maya Chen",
                    authorUsername = "maya.chen",
                ),
                InboxNote(
                    trayItemId = "preview-music",
                    noteStyle = 1,
                    authorName = "Dev Patel",
                    music = NoteMusic(title = "Demo Song", artist = "Demo Artist"),
                ),
            ),
        )
    }
}

@Preview(
    name = "Inbox dark",
    showBackground = true,
    widthDp = 390,
    heightDp = 844,
    backgroundColor = 0xFF10131C,
)
@Composable
private fun InboxDarkPreview() {
    InstaDMTheme(darkTheme = true, dynamicColor = false) {
        InboxScreen(
            conversations = sampleConversations(),
            onConversationClick = {},
            viewerName = "Alex Rivera",
        )
    }
}
