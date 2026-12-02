package io.github.mikeyphw.instadmx.media

import com.goldrift.instadm.ui.chat.ChatMessage
import com.goldrift.instadm.ui.chat.isAdminNotice
import com.goldrift.instadm.ui.chat.isReactionLog
import com.goldrift.instadm.ui.chat.isServerMessage
import com.goldrift.instadm.data.MessageMedia

internal data class GalleryEntry(val message: ChatMessage, val media: MessageMedia) {
    val key: Pair<String, Int> get() = message.id to media.partIndex
    val category: ExportCategory? get() = media.exportCategory
}

internal fun collectGalleryEntries(messages: List<ChatMessage>): List<GalleryEntry> =
    messages.asReversed().filter { it.isServerMessage() && !it.isAdminNotice() && !it.isReactionLog() }
        .flatMap { message ->
            message.media.filter { it.isRestricted || it.exportCategory != null }
                .map { GalleryEntry(message, it) }
        }.distinctBy { it.key }

