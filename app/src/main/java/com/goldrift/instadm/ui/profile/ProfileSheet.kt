package com.goldrift.instadm.ui.profile

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.goldrift.instadm.R
import com.goldrift.instadm.ui.chat.initialsOf
import com.goldrift.instadm.ui.components.ExpressiveStateBadge
import kotlinx.coroutines.CancellationException

/** What a row already knows about an account, used as the sheet's first header. */
data class ProfileTarget(
    val igId: String,
    val username: String = "",
    val name: String = "",
    val avatarUrl: String = "",
    val verified: Boolean = false,
    /** Set when opened from a chat whose theme can be customized. */
    val chatThreadId: String = "",
)

internal val ProfileTargetSaver: Saver<ProfileTarget?, Any> = mapSaver(
    save = { target ->
        if (target == null) {
            emptyMap()
        } else {
            mapOf(
                "igid" to target.igId,
                "username" to target.username,
                "name" to target.name,
                "avatar" to target.avatarUrl,
                "verified" to target.verified,
                "chat_thread_id" to target.chatThreadId,
            )
        }
    },
    restore = { values ->
        if (values.isEmpty()) {
            null
        } else {
            ProfileTarget(
                igId = values["igid"] as String,
                username = values["username"] as String,
                name = values["name"] as String,
                avatarUrl = values["avatar"] as String,
                verified = values["verified"] as Boolean,
                chatThreadId = values["chat_thread_id"] as? String ?: "",
            )
        }
    },
)

internal sealed interface ProfileUiState {
    data object Loading : ProfileUiState

    data class Loaded(val profile: Profile) : ProfileUiState

    data class Failed(val message: String) : ProfileUiState
}

/**
 * Expressive account sheet. It lives outside the NavHost so opening it keeps
 * the inbox list and its two-pane detail selection in place.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ProfileSheet(
    target: ProfileTarget?,
    loadProfile: suspend (String) -> Profile,
    onDismiss: () -> Unit,
    onViewAvatar: (String) -> Unit,
    onChangeChatTheme: (() -> Unit)? = null,
) {
    // A new open re-queries even for the same account: friendship flags can
    // change while the sheet is closed.
    var openGeneration by rememberSaveable { mutableIntStateOf(0) }
    var wasOpen by rememberSaveable { mutableStateOf(false) }
    if (target != null) {
        if (!wasOpen) openGeneration++
        wasOpen = true
    } else {
        wasOpen = false
    }
    var state by remember(openGeneration) {
        mutableStateOf<ProfileUiState>(ProfileUiState.Loading)
    }
    var retryToken by remember(openGeneration) { mutableIntStateOf(0) }
    LaunchedEffect(target?.igId, openGeneration, retryToken) {
        val igId = target?.igId ?: return@LaunchedEffect
        state = ProfileUiState.Loading
        state = try {
            ProfileUiState.Loaded(loadProfile(igId))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            ProfileUiState.Failed(error.message.orEmpty())
        }
    }

    if (target == null) return
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        val motion = MaterialTheme.motionScheme
        val bottomSpacer = if (onChangeChatTheme != null) 16.dp else 80.dp
        Column(modifier = Modifier.fillMaxWidth()) {
            AnimatedContent(
                targetState = state,
                transitionSpec = {
                    fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
                },
                label = "profileState",
            ) { uiState ->
                when (uiState) {
                    ProfileUiState.Loading -> ProfileLoading(
                        target = target,
                        onViewAvatar = onViewAvatar,
                        bottomSpacer = bottomSpacer,
                    )

                    is ProfileUiState.Loaded -> ProfileContent(
                        profile = uiState.profile,
                        onViewAvatar = onViewAvatar,
                        bottomSpacer = bottomSpacer,
                    )

                    is ProfileUiState.Failed -> ProfileFailed(
                        message = uiState.message,
                        onRetry = { retryToken++ },
                        bottomSpacer = bottomSpacer,
                    )
                }
            }
            if (onChangeChatTheme != null) {
                FilledTonalButton(
                    onClick = onChangeChatTheme,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Palette,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.chat_theme_title))
                }
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProfileLoading(
    target: ProfileTarget,
    onViewAvatar: (String) -> Unit,
    bottomSpacer: androidx.compose.ui.unit.Dp,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ProfileHeader(
            avatarUrl = target.avatarUrl,
            name = target.name.ifBlank { target.username },
            username = target.username,
            verified = target.verified,
            colorSeed = target.igId.ifBlank { target.username },
            onViewAvatar = { onViewAvatar(target.avatarUrl) },
        )
        Spacer(Modifier.height(24.dp))
        val loading = stringResource(R.string.profile_loading)
        LoadingIndicator(modifier = Modifier.semantics { contentDescription = loading })
        Spacer(Modifier.height(bottomSpacer))
    }
}

@Composable
private fun ProfileContent(
    profile: Profile,
    onViewAvatar: (String) -> Unit,
    bottomSpacer: androidx.compose.ui.unit.Dp,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        ProfileHeader(
            avatarUrl = profile.avatarUrl,
            name = profile.name,
            username = profile.username,
            verified = profile.isVerified,
            colorSeed = profile.igId.ifBlank { profile.username },
            onViewAvatar = { onViewAvatar(profile.avatarUrl) },
            following = profile.following,
            blocking = profile.blocking,
            isRestricted = profile.isRestricted,
        )
        Spacer(Modifier.height(bottomSpacer))
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProfileFailed(
    message: String,
    onRetry: () -> Unit,
    bottomSpacer: androidx.compose.ui.unit.Dp,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ExpressiveStateBadge(
            shape = MaterialShapes.SoftBurst.toShape(),
            icon = Icons.Rounded.CloudOff,
            containerColor = MaterialTheme.colorScheme.errorContainer,
            iconTint = MaterialTheme.colorScheme.onErrorContainer,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.profile_error),
            style = MaterialTheme.typography.titleLargeEmphasized,
            textAlign = TextAlign.Center,
        )
        if (message.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(20.dp))
        Button(onClick = onRetry, shapes = ButtonDefaults.shapes()) {
            Text(stringResource(R.string.profile_retry))
        }
        Spacer(Modifier.height(bottomSpacer))
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProfileHeader(
    avatarUrl: String,
    name: String,
    username: String,
    verified: Boolean,
    colorSeed: String,
    onViewAvatar: () -> Unit,
    following: Boolean? = null,
    blocking: Boolean = false,
    isRestricted: Boolean = false,
) {
    val viewLabel = stringResource(R.string.profile_view_avatar)
    val avatarDescription = stringResource(R.string.profile_photo)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                .clickable(onClick = onViewAvatar)
                .semantics {
                    contentDescription = avatarDescription
                    onClick(viewLabel) {
                        onViewAvatar()
                        true
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initialsOf(name.ifBlank { username }),
                style = MaterialTheme.typography.titleLargeEmphasized,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            if (avatarUrl.isNotBlank()) {
                AsyncImage(
                    model = avatarUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(40.dp),
                )
            }
        }
        Spacer(Modifier.width(20.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = name.ifBlank { username },
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (verified) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Rounded.Verified,
                        contentDescription = stringResource(R.string.search_verified),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (username.isNotBlank()) {
                    Text(
                        text = "@$username",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (following != null) {
                    ProfileFlagBadge(
                        text = stringResource(
                            if (following) R.string.profile_following else R.string.profile_not_following,
                        ),
                        containerColor = if (following) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (following) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (blocking) {
                    ProfileFlagBadge(
                        text = stringResource(R.string.profile_blocking),
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                if (isRestricted) {
                    ProfileFlagBadge(
                        text = stringResource(R.string.profile_restricted),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileFlagBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(percent = 50),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
