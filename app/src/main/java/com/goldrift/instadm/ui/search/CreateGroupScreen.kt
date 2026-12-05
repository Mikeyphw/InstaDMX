package com.goldrift.instadm.ui.search

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.R
import com.goldrift.instadm.ui.chat.GROUP_MAX_RECIPIENTS
import com.goldrift.instadm.ui.chat.GroupCreationResult
import com.goldrift.instadm.ui.chat.initialsOf
import com.goldrift.instadm.ui.chat.isAlreadyGroupMember
import com.goldrift.instadm.ui.chat.isGroupRecipientCountValid
import com.goldrift.instadm.ui.components.Avatar
import com.goldrift.instadm.ui.components.ExpressiveStateBadge
import com.goldrift.instadm.ui.components.confirm
import com.goldrift.instadm.ui.theme.InstaDMTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val GROUP_SEARCH_DEBOUNCE_MS = 350L

private sealed interface GroupSearchState {
    data object Idle : GroupSearchState
    data object Searching : GroupSearchState
    data class Results(val users: List<SearchUser>) : GroupSearchState
    data class Error(val message: String) : GroupSearchState
}

/**
 * Picks group members before the group exists. Instagram creates the thread on
 * submit, so nothing is written until [onCreate] succeeds.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CreateGroupScreen(
    search: suspend (query: String) -> List<SearchUser>,
    viewerFbid: Long,
    viewerIgId: String,
    onCreate: suspend (recipients: List<SearchUser>, title: String) -> GroupCreationResult,
    onCreated: (threadId: String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var searchState by remember { mutableStateOf<GroupSearchState>(GroupSearchState.Idle) }
    var selected by remember { mutableStateOf<List<SearchUser>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val searchErrorFallback = stringResource(R.string.search_error)
    val canCreate = isGroupRecipientCountValid(selected.size) && !busy

    LaunchedEffect(query) {
        val needle = query.trim()
        if (needle.isEmpty()) {
            searchState = GroupSearchState.Idle
            return@LaunchedEffect
        }
        searchState = GroupSearchState.Searching
        delay(GROUP_SEARCH_DEBOUNCE_MS)
        searchState = try {
            GroupSearchState.Results(search(needle))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            GroupSearchState.Error(
                error.message?.takeIf { it.isNotBlank() } ?: searchErrorFallback,
            )
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                        ),
                    )
                    .padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { if (!busy) onBack() },
                    enabled = !busy,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.chat_back),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(R.string.group_create_title),
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                )
                Button(
                    onClick = {
                        if (!canCreate) return@Button
                        busy = true
                        errorMessage = null
                        scope.launch {
                            val result = onCreate(selected, title)
                            busy = false
                            if (result.threadId.isNotBlank()) {
                                if (result.error.isNotBlank()) {
                                    Toast.makeText(context, result.error, Toast.LENGTH_LONG).show()
                                }
                                haptic.confirm()
                                onCreated(result.threadId)
                            } else {
                                errorMessage = result.error
                            }
                        }
                    },
                    enabled = canCreate,
                    shapes = ButtonDefaults.shapes(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    if (busy) {
                        LoadingIndicator(modifier = Modifier.size(18.dp))
                    } else {
                        Text(stringResource(R.string.group_create_action))
                    }
                }
            }
        },
    ) { innerPadding ->
        val sheetShape = RoundedCornerShape(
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
                )
                .imePadding(),
            shape = sheetShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(Modifier.fillMaxSize()) {
                TextField(
                    value = title,
                    onValueChange = { title = it },
                    enabled = !busy,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.group_create_name_hint)) },
                    shape = CircleShape,
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                )

                TextField(
                    value = query,
                    onValueChange = { query = it },
                    enabled = !busy,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.group_create_search_hint)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.search_clear),
                                    modifier = Modifier.size(20.dp),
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
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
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
                                enabled = !busy,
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
                                avatar = {
                                    Avatar(
                                        initials = initialsOf(user.displayName),
                                        size = 20.dp,
                                        imageUrl = user.avatarUrl,
                                        colorSeed = user.fbid,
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

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.group_create_selected_count,
                            selected.size,
                            GROUP_MAX_RECIPIENTS,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (selected.size >= GROUP_MAX_RECIPIENTS) {
                        Text(
                            text = stringResource(R.string.group_create_limit_reached),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                AnimatedVisibility(visible = errorMessage != null) {
                    val message = errorMessage
                    if (message != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .background(MaterialTheme.colorScheme.errorContainer)
                                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { errorMessage = null }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.banner_dismiss),
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                when (val current = searchState) {
                    GroupSearchState.Idle -> GroupPickerHint(
                        icon = Icons.Rounded.GroupAdd,
                        text = stringResource(R.string.group_create_prompt),
                    )

                    GroupSearchState.Searching -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        LoadingIndicator()
                    }

                    is GroupSearchState.Error -> GroupPickerHint(
                        icon = Icons.Rounded.SearchOff,
                        text = current.message,
                        isError = true,
                    )

                    is GroupSearchState.Results -> {
                        // The viewer cannot be a recipient of their own new group.
                        val visible = current.users
                            .filterNot { user ->
                                isAlreadyGroupMember(
                                    candidate = user,
                                    participants = emptyList(),
                                    viewerFbid = viewerFbid,
                                    viewerIgId = viewerIgId,
                                )
                            }
                            .distinctBy { it.igId.ifBlank { it.fbid } }
                        if (visible.isEmpty()) {
                            GroupPickerHint(
                                icon = Icons.Rounded.SearchOff,
                                text = stringResource(R.string.search_no_results, query.trim()),
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 6.dp,
                                    bottom = 16.dp,
                                ),
                                verticalArrangement = Arrangement.spacedBy(
                                    ListItemDefaults.SegmentedGap,
                                ),
                            ) {
                                itemsIndexed(
                                    items = visible,
                                    key = { _, user -> user.igId.ifBlank { user.fbid } },
                                ) { index, user ->
                                    val isSelected = selected.any { it.fbid == user.fbid }
                                    val atLimit = selected.size >= GROUP_MAX_RECIPIENTS
                                    val canSelect = (!atLimit || isSelected) && !busy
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
                                            count = visible.size,
                                        ),
                                        colors = ListItemDefaults.segmentedColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            supportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        ),
                                        leadingContent = {
                                            Avatar(
                                                initials = initialsOf(user.displayName),
                                                size = 44.dp,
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
                                                    style = MaterialTheme.typography.titleMedium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                )
                                                if (user.verified) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Verified,
                                                        contentDescription = stringResource(
                                                            R.string.search_verified,
                                                        ),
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
                                        trailingContent = if (isSelected) {
                                            {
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
                                        } else {
                                            null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun GroupPickerHint(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    isError: Boolean = false,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ExpressiveStateBadge(
            shape = if (isError) {
                MaterialShapes.SoftBurst.toShape()
            } else {
                MaterialShapes.Cookie7Sided.toShape()
            },
            icon = icon,
            containerColor = if (isError) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
            iconTint = if (isError) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isError) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun CreateGroupPreview() {
    InstaDMTheme(darkTheme = false, dynamicColor = false) {
        CreateGroupScreen(
            search = { sampleGroupSearchUsers() },
            viewerFbid = 100L,
            viewerIgId = "ig-viewer",
            onCreate = { _, _ -> GroupCreationResult(threadId = "g1") },
            onCreated = {},
            onBack = {},
        )
    }
}

private fun sampleGroupSearchUsers(): List<SearchUser> = listOf(
    SearchUser(fbid = "1", igId = "ig-maya", username = "maya.chen", name = "Maya Chen", verified = true),
    SearchUser(fbid = "2", igId = "ig-dev", username = "dev.patel", name = "Dev Patel"),
    SearchUser(fbid = "3", igId = "ig-sofia", username = "sofia.rossi", name = "Sofia Rossi"),
)
