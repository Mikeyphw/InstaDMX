package io.github.mikeyphw.instadmx.media

import com.goldrift.instadm.ui.chat.Conversation
import com.goldrift.instadm.ui.chat.MediaLoader
import com.goldrift.instadm.ui.chat.MessageSender
import com.goldrift.instadm.ui.chat.isViewableChatMedia
import com.goldrift.instadm.ui.chat.shareMediaFile
import com.goldrift.instadm.ui.chat.viewOnceNoticeText
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import android.widget.Toast

private enum class GalleryFilter { All, Photo, Video, Reel, Shared, Voice, File, Limited }

private fun GalleryEntry.matches(filter: GalleryFilter): Boolean = when (filter) {
    GalleryFilter.All -> true
    GalleryFilter.Limited -> media.isRestricted
    GalleryFilter.Photo -> category == ExportCategory.Photo
    GalleryFilter.Video -> category == ExportCategory.Video
    GalleryFilter.Reel -> category == ExportCategory.Reel
    GalleryFilter.Shared -> category == ExportCategory.Shared
    GalleryFilter.Voice -> category == ExportCategory.Voice
    GalleryFilter.File -> category == ExportCategory.File
}

@Composable
private fun galleryLabel(filter: GalleryFilter): String = stringResource(when (filter) {
    GalleryFilter.All -> R.string.instadmx_gallery_all
    GalleryFilter.Photo -> R.string.instadmx_gallery_photos
    GalleryFilter.Video -> R.string.instadmx_gallery_videos
    GalleryFilter.Reel -> R.string.instadmx_gallery_reels
    GalleryFilter.Shared -> R.string.instadmx_gallery_shared
    GalleryFilter.Voice -> R.string.instadmx_gallery_voice
    GalleryFilter.File -> R.string.instadmx_gallery_files
    GalleryFilter.Limited -> R.string.instadmx_gallery_limited
})

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationMediaSheet(
    conversation: Conversation,
    viewerName: String,
    loadMedia: MediaLoader?,
    onLoadOlder: () -> Unit,
    onOpenMedia: (GalleryEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val entries = remember(conversation.messages) { collectGalleryEntries(conversation.messages) }
    var filter by remember(conversation.id) { mutableStateOf(GalleryFilter.All) }
    var selected by remember(conversation.id) { mutableStateOf<Set<Pair<String, Int>>>(emptySet()) }
    val eligibleKeys = entries.filter { it.category != null }.mapTo(HashSet()) { it.key }
    val activeSelection = selected.intersect(eligibleKeys)
    LaunchedEffect(eligibleKeys) { selected = selected.intersect(eligibleKeys) }
    val selectedEntries = entries.filter { it.key in activeSelection }
    val exporter = rememberMediaExporter(loadMedia)
    val scope = rememberCoroutineScope()
    var opening by remember(conversation.id) { mutableStateOf(false) }
    val busy = exporter.busy || opening
    ModalBottomSheet(onDismissRequest = { if (!exporter.busy) onDismiss() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.instadmx_gallery_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.instadmx_gallery_loaded_only), style = MaterialTheme.typography.bodySmall)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GalleryFilter.entries.forEach { item ->
                    FilterChip(selected = item == filter, enabled = !busy, onClick = { filter = item }, label = { Text(galleryLabel(item)) })
                }
            }
            val filtered = entries.filter { it.matches(filter) }
            if (filtered.isEmpty()) Text(stringResource(R.string.instadmx_gallery_empty), Modifier.padding(vertical = 12.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(filtered, key = { "${it.message.id}:${it.media.partIndex}" }) { entry ->
                    val media = entry.media
                    val label = if (media.isRestricted) stringResource(viewOnceNoticeText(media)) else when (entry.category) {
                        ExportCategory.Photo -> galleryLabel(GalleryFilter.Photo)
                        ExportCategory.Video -> galleryLabel(GalleryFilter.Video)
                        ExportCategory.Reel -> galleryLabel(GalleryFilter.Reel)
                        ExportCategory.Shared -> galleryLabel(GalleryFilter.Shared)
                        ExportCategory.Voice -> galleryLabel(GalleryFilter.Voice)
                        ExportCategory.File -> galleryLabel(GalleryFilter.File)
                        null -> galleryLabel(GalleryFilter.All)
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (entry.category != null) {
                            Checkbox(
                                checked = entry.key in activeSelection,
                                enabled = !busy && (entry.key in activeSelection || activeSelection.size < 100),
                                onCheckedChange = { checked ->
                                    selected = if (checked && activeSelection.size < 100) activeSelection + entry.key
                                        else if (!checked) activeSelection - entry.key else activeSelection
                                },
                            )
                        }
                        val openExternal = entry.category == ExportCategory.Voice || entry.category == ExportCategory.File
                        val openable = media.isRestricted || (openExternal && loadMedia != null) ||
                            (!openExternal && isViewableChatMedia(media))
                        Column(
                            Modifier.weight(1f).then(
                                if (openable && !busy) Modifier.clickable {
                                    when {
                                        media.isRestricted -> openInstagramInbox(context)
                                        openExternal -> {
                                            val loader = loadMedia ?: return@clickable
                                            opening = true
                                            scope.launch {
                                                try {
                                                    val file = loader(conversation.id, entry.message.id, media)
                                                    shareMediaFile(context, file, media, open = true)
                                                } catch (cancelled: CancellationException) {
                                                    throw cancelled
                                                } catch (_: Exception) {
                                                    Toast.makeText(context, R.string.media_viewer_share_error, Toast.LENGTH_SHORT).show()
                                                } finally {
                                                    opening = false
                                                }
                                            }
                                        }
                                        else -> onOpenMedia(entry)
                                    }
                                } else Modifier,
                            ).padding(8.dp),
                        ) {
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                            val sender = if (entry.message.sender == MessageSender.Me) viewerName else entry.message.senderName.ifBlank { conversation.contact.name }
                            Text(listOf(sender, entry.message.timestamp).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        }
                        if (media.isRestricted) TextButton(onClick = { openInstagramInbox(context) }, enabled = !busy) {
                            Text(stringResource(R.string.instadmx_gallery_open))
                        }
                    }
                }
            }
            if (opening) Text(stringResource(R.string.instadmx_gallery_opening), style = MaterialTheme.typography.bodySmall)
            if (conversation.hasMoreOlder) {
                TextButton(onClick = onLoadOlder, enabled = !conversation.isLoadingOlder && !busy) {
                    Text(stringResource(when {
                        conversation.isLoadingOlder -> R.string.instadmx_gallery_loading
                        conversation.olderError -> R.string.chat_older_retry
                        else -> R.string.instadmx_gallery_older
                    }))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { selected = emptySet() }, enabled = selectedEntries.isNotEmpty() && !busy) {
                    Text(stringResource(R.string.instadmx_gallery_clear))
                }
                Button(
                    onClick = {
                        exporter.choose(selectedEntries.map { MediaExportRequest(conversation.id, it.message.id, it.media) })
                    },
                    enabled = selectedEntries.isNotEmpty() && !busy && loadMedia != null,
                ) {
                    Text(stringResource(R.string.instadmx_gallery_save_count, selectedEntries.size))
                }
            }
        }
    }
}
