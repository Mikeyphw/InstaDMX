package com.goldrift.instadm.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.SheetValue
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.goldrift.instadm.R
import com.goldrift.instadm.ui.theme.LocalDarkTheme
import com.goldrift.instadm.ui.theme.LocalMessageBubbleColors
import kotlinx.coroutines.launch

/** Draws a chat theme's solid thread background and optional wallpaper image. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChatThemeBackdrop(palette: ChatThemePalette, modifier: Modifier = Modifier) {
    val background by animateColorAsState(
        targetValue = palette.canvasBackground,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "chatThemeBackdropColor",
    )
    Box(modifier = modifier.background(background)) {
        val url = palette.canvasImageUrl
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatThemeSheet(
    threadId: String,
    activeThemeId: String,
    loadThemes: suspend () -> ChatThemeCatalog?,
    onApply: suspend (String) -> String?,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    var catalog by remember(threadId) { mutableStateOf<ChatThemeCatalog?>(null) }
    var loading by remember(threadId) { mutableStateOf(true) }
    var applyingId by remember(threadId) { mutableStateOf<String?>(null) }
    var error by remember(threadId) { mutableStateOf<String?>(null) }

    LaunchedEffect(threadId) {
        loading = true
        catalog = loadThemes()
        loading = false
        if (catalog == null) {
            error = null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Palette,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.chat_theme_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (error != null) {
                Text(
                    text = error!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
            when {
                loading -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                catalog == null -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(R.string.chat_theme_load_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = {
                        scope.launch {
                            loading = true
                            catalog = loadThemes()
                            loading = false
                        }
                    }) {
                        Text(stringResource(R.string.chat_theme_retry))
                    }
                }
                else -> {
                    val darkTheme = LocalDarkTheme.current
                    val defaultBubbles = LocalMessageBubbleColors.current
                    val options = remember(catalog) {
                        selectableThemeOptions(catalog!!.options)
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 132.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 520.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item(key = DefaultChatThemeID) {
                            ThemeTile(
                                name = stringResource(R.string.chat_theme_default),
                                bubbleColors = listOf(defaultBubbles.outgoing),
                                backgroundUrl = null,
                                iconUrl = null,
                                isDefaultTile = true,
                                selected = activeThemeId.isBlank() ||
                                    activeThemeId == DefaultChatThemeID,
                                applying = applyingId == DefaultChatThemeID,
                                onClick = {
                                    if (applyingId != null) return@ThemeTile
                                    applyingId = DefaultChatThemeID
                                    scope.launch {
                                        val failure = onApply(DefaultChatThemeID)
                                        applyingId = null
                                        if (failure == null) {
                                            error = null
                                            onDismiss()
                                        } else {
                                            error = failure
                                        }
                                    }
                                },
                            )
                        }
                        items(
                            items = options,
                            key = { it.id },
                        ) { rawOption ->
                            val option = rawOption.forColorMode(darkTheme)
                            val selected = option.id == activeThemeId
                            ThemeTile(
                                name = option.name.ifBlank { option.subtitle },
                                bubbleColors = option.gradientColors.mapNotNull(::chatThemeColor),
                                backgroundUrl = option.backgroundAsset?.preferredUrl,
                                iconUrl = option.iconUrl,
                                isDefaultTile = false,
                                selected = selected,
                                applying = applyingId == option.id,
                                onClick = {
                                    if (applyingId != null || selected) return@ThemeTile
                                    applyingId = option.id
                                    scope.launch {
                                        val failure = onApply(option.id)
                                        applyingId = null
                                        if (failure == null) {
                                            error = null
                                            onDismiss()
                                        } else {
                                            error = failure
                                        }
                                    }
                                },
                            )
                        }
                    }
                    val subtitle = options.firstOrNull { it.id == activeThemeId }?.subtitle
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeTile(
    name: String,
    bubbleColors: List<Color>,
    backgroundUrl: String?,
    iconUrl: String?,
    isDefaultTile: Boolean,
    selected: Boolean,
    applying: Boolean,
    onClick: () -> Unit,
) {
    val fallback = MaterialTheme.colorScheme.surfaceContainer
    val bubbleBrush = when {
        bubbleColors.size >= 2 -> Brush.linearGradient(bubbleColors)
        bubbleColors.size == 1 -> Brush.linearGradient(listOf(bubbleColors[0], bubbleColors[0]))
        else -> Brush.linearGradient(
            listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primary),
        )
    }
    val hasBackground = !backgroundUrl.isNullOrBlank()
    Surface(
        shape = RoundedCornerShape(16.dp),
        border = if (selected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        },
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.35f)
                    .background(
                        if (isDefaultTile || hasBackground) {
                            Brush.linearGradient(listOf(fallback, fallback))
                        } else {
                            bubbleBrush
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (hasBackground) {
                    AsyncImage(
                        model = backgroundUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                if (isDefaultTile || hasBackground) {
                    Column(
                        modifier = Modifier
                            .matchParentSize()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.Start)
                                .width(44.dp)
                                .height(12.dp)
                                .clip(CircleShape)
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(
                                        alpha = 0.9f,
                                    ),
                                ),
                        )
                        Spacer(Modifier.height(5.dp))
                        Box(
                            modifier = Modifier
                                .align(Alignment.End)
                                .width(54.dp)
                                .height(12.dp)
                                .clip(CircleShape)
                                .background(bubbleBrush),
                        )
                    }
                }
                if (!iconUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = iconUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(38.dp),
                    )
                }
                if (applying) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(26.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                } else if (selected) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(22.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
            Text(
                text = name,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}
