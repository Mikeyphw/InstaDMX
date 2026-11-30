package com.goldrift.instadm.ui.chat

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.R
import com.goldrift.instadm.data.ExportCategory

private enum class GalleryFilter { All, Photo, Video, Reel, Voice, File, Limited }

private fun GalleryEntry.matches(filter: GalleryFilter): Boolean = when (filter) {
    GalleryFilter.All -> true
    GalleryFilter.Limited -> media.viewOnce
    GalleryFilter.Photo -> category == ExportCategory.Photo
    GalleryFilter.Video -> category == ExportCategory.Video
    GalleryFilter.Reel -> category == ExportCategory.Reel
    GalleryFilter.Voice -> category == ExportCategory.Voice
    GalleryFilter.File -> category == ExportCategory.File
}

@Composable
private fun galleryLabel(filter: GalleryFilter): String = stringResource(when (filter) {
    GalleryFilter.All -> R.string.instadmx_gallery_all
    GalleryFilter.Photo -> R.string.instadmx_gallery_photos
    GalleryFilter.Video -> R.string.instadmx_gallery_videos
    GalleryFilter.Reel -> R.string.instadmx_gallery_reels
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
    val selectedEntries = entries.filter { it.category != null && it.key in selected }
    val exporter = rememberMediaExporter(loadMedia)
    ModalBottomSheet(onDismissRequest = { if (!exporter.busy) onDismiss() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.instadmx_gallery_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.instadmx_gallery_loaded_only), style = MaterialTheme.typography.bodySmall)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GalleryFilter.entries.forEach { item ->
                    FilterChip(selected = item == filter, onClick = { filter = item }, label = { Text(galleryLabel(item)) })
                }
            }
            val filtered = entries.filter { it.matches(filter) }
            if (filtered.isEmpty()) Text(stringResource(R.string.instadmx_gallery_empty), Modifier.padding(vertical = 12.dp))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(filtered, key = { "${it.message.id}:${it.media.partIndex}" }) { entry ->
                    val media = entry.media
                    val label = if (media.viewOnce) stringResource(viewOnceNoticeText(media)) else when (entry.category) {
                        ExportCategory.Photo -> galleryLabel(GalleryFilter.Photo)
                        ExportCategory.Video -> galleryLabel(GalleryFilter.Video)
                        ExportCategory.Reel -> galleryLabel(GalleryFilter.Reel)
                        ExportCategory.Voice -> galleryLabel(GalleryFilter.Voice)
                        ExportCategory.File -> galleryLabel(GalleryFilter.File)
                        null -> galleryLabel(GalleryFilter.All)
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (entry.category != null) {
                            Checkbox(
                                checked = entry.key in selected,
                                enabled = !exporter.busy && (entry.key in selected || selectedEntries.size < 100),
                                onCheckedChange = { checked -> selected = if (checked) selected + entry.key else selected - entry.key },
                            )
                        }
                        val openable = media.viewOnce || isViewableChatMedia(media)
                        Column(
                            Modifier.weight(1f).then(
                                if (openable && !exporter.busy) Modifier.clickable {
                                    if (media.viewOnce) openInstagramInbox(context) else onOpenMedia(entry)
                                } else Modifier,
                            ).padding(8.dp),
                        ) {
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                            val sender = if (entry.message.sender == MessageSender.Me) viewerName else entry.message.senderName.ifBlank { conversation.contact.name }
                            Text(listOf(sender, entry.message.timestamp).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        }
                        if (media.viewOnce) TextButton(onClick = { openInstagramInbox(context) }, enabled = !exporter.busy) {
                            Text(stringResource(R.string.instadmx_gallery_open))
                        }
                    }
                }
            }
            if (conversation.hasMoreOlder) {
                TextButton(onClick = onLoadOlder, enabled = !conversation.isLoadingOlder && !exporter.busy) {
                    Text(stringResource(if (conversation.isLoadingOlder) R.string.instadmx_gallery_loading else R.string.instadmx_gallery_older))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { selected = emptySet() }, enabled = selectedEntries.isNotEmpty() && !exporter.busy) {
                    Text(stringResource(R.string.instadmx_gallery_clear))
                }
                Button(
                    onClick = {
                        exporter.choose(selectedEntries.map { MediaExportRequest(conversation.id, it.message.id, it.media) })
                    },
                    enabled = selectedEntries.isNotEmpty() && !exporter.busy && loadMedia != null,
                ) {
                    Text(stringResource(R.string.instadmx_gallery_save_count, selectedEntries.size))
                }
            }
        }
    }
}
