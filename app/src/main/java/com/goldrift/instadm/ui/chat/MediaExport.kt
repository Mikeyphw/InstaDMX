package com.goldrift.instadm.ui.chat

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.goldrift.instadm.R
import com.goldrift.instadm.data.MessageMedia
import com.goldrift.instadm.data.ExportOutcome
import com.goldrift.instadm.data.MediaExportDestination
import com.goldrift.instadm.data.exportVerifiedMedia
import com.goldrift.instadm.data.validExportPrefix
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

internal data class MediaExportRequest(
    val threadId: String,
    val messageId: String,
    val media: MessageMedia,
)

private val exportMutex = Mutex()

private suspend fun exportMedia(
    resolver: ContentResolver,
    tree: Uri,
    source: File,
    media: MessageMedia,
    prefix: String,
): ExportOutcome = withContext(Dispatchers.IO) {
    val category = requireNotNull(media.exportCategory)
    require(source.isFile) { "Media file is unavailable" }
    val coroutine = currentCoroutineContext()
    val checkActive = { coroutine.ensureActive() }
    val treeId = DocumentsContract.getTreeDocumentId(tree)
    val folder = DocumentsContract.buildDocumentUriUsingTree(tree, treeId)
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId)
    val destination = object : MediaExportDestination<Uri> {
        override fun find(name: String): List<Uri> = resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    checkActive()
                    if (cursor.getString(1) == name) {
                        add(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)))
                    }
                }
            }
        } ?: error("Cannot inspect the selected folder")

        override fun create(name: String, mime: String): Uri =
            requireNotNull(DocumentsContract.createDocument(resolver, folder, mime, name))
        override fun read(entry: Uri) = requireNotNull(resolver.openInputStream(entry))
        override fun write(entry: Uri) = requireNotNull(resolver.openOutputStream(entry, "wt"))
        override fun remove(entry: Uri): Boolean = DocumentsContract.deleteDocument(resolver, entry)
    }
    exportMutex.withLock {
        exportVerifiedMedia(source::inputStream, category, source.name, destination, prefix, checkActive)
    }
}

private data class ExportProgress(
    val total: Int,
    val saved: Int = 0,
    val duplicate: Int = 0,
    val failed: Int = 0,
    val running: Boolean = true,
    val cancelled: Boolean = false,
)

internal class MediaExporter(val busy: Boolean, val choose: (List<MediaExportRequest>) -> Unit)

@Composable
internal fun rememberMediaExporter(loadMedia: MediaLoader?): MediaExporter {
    val context = LocalContext.current.applicationContext
    val loader by rememberUpdatedState(loadMedia)
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<List<MediaExportRequest>>(emptyList()) }
    var progress by remember { mutableStateOf<ExportProgress?>(null) }
    var showNaming by remember { mutableStateOf(false) }
    var prefix by remember { mutableStateOf("instadmx") }
    var job by remember { mutableStateOf<Job?>(null) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val requests = pending
        val exportPrefix = prefix
        pending = emptyList()
        if (tree != null && requests.isNotEmpty()) {
            progress = ExportProgress(requests.size)
            job = scope.launch {
                var result = ExportProgress(requests.size)
                try {
                    for (request in requests) {
                        ensureActive()
                        try {
                            requireNotNull(request.media.exportCategory)
                            // A viewer snapshot may be stale. Re-enter the guarded loader even for a cached file.
                            val file = requireNotNull(loader)(request.threadId, request.messageId, request.media)
                            when (exportMedia(context.contentResolver, tree, file, request.media, exportPrefix)) {
                                ExportOutcome.Saved -> result = result.copy(saved = result.saved + 1)
                                ExportOutcome.Duplicate -> result = result.copy(duplicate = result.duplicate + 1)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            result = result.copy(failed = result.failed + 1)
                        }
                        progress = result
                    }
                } catch (cancelled: CancellationException) {
                    result = result.copy(cancelled = true)
                    throw cancelled
                } finally {
                    progress = result.copy(running = false)
                }
            }
        }
    }
    if (showNaming) {
        AlertDialog(
            onDismissRequest = { showNaming = false; pending = emptyList() },
            title = { Text(stringResource(R.string.instadmx_export_naming)) },
            text = {
                OutlinedTextField(
                    value = prefix,
                    onValueChange = { if (it.length <= 32) prefix = it },
                    singleLine = true,
                    isError = !validExportPrefix(prefix),
                    label = { Text(stringResource(R.string.instadmx_export_prefix)) },
                    supportingText = { Text(stringResource(R.string.instadmx_export_prefix_hint)) },
                )
            },
            confirmButton = {
                Button(enabled = validExportPrefix(prefix), onClick = {
                    showNaming = false
                    try {
                        pickFolder.launch(null)
                    } catch (_: Exception) {
                        progress = ExportProgress(pending.size, failed = pending.size, running = false)
                        pending = emptyList()
                    }
                }) { Text(stringResource(R.string.instadmx_export_save)) }
            },
            dismissButton = { TextButton(onClick = { showNaming = false; pending = emptyList() }) { Text(stringResource(R.string.instadmx_export_cancel)) } },
        )
    }
    progress?.let { result ->
        AlertDialog(
            onDismissRequest = { if (!result.running) progress = null },
            title = { Text(stringResource(R.string.instadmx_export_title)) },
            text = {
                Text(stringResource(
                    if (result.cancelled) R.string.instadmx_export_cancelled else if (result.failed > 0 && !result.running) R.string.instadmx_export_failed else R.string.instadmx_export_progress,
                    result.saved, result.duplicate, result.failed, result.total,
                ))
            },
            confirmButton = {
                if (result.running) {
                    TextButton(onClick = { job?.cancel() }) { Text(stringResource(R.string.instadmx_export_cancel)) }
                } else {
                    Button(onClick = { progress = null }) { Text(stringResource(R.string.instadmx_export_done)) }
                }
            },
        )
    }
    return MediaExporter(pending.isNotEmpty() || progress != null) { requests ->
        if (pending.isEmpty() && progress == null) {
            val eligible = requests.filter { it.media.exportCategory != null }
                .distinctBy { Triple(it.threadId, it.messageId, it.media.partIndex) }
                .take(100)
            if (eligible.isNotEmpty() && eligible.size == requests.size) {
                pending = eligible
                showNaming = true
            }
        }
    }
}

internal fun openInstagramInbox(context: Context) {
    try {
        context.startActivity(android.content.Intent(
            android.content.Intent.ACTION_VIEW,
            Uri.parse("https://www.instagram.com/direct/inbox/"),
        ).setPackage("com.instagram.android"))
    } catch (_: Exception) {
        android.widget.Toast.makeText(context, R.string.instadmx_instagram_unavailable, android.widget.Toast.LENGTH_SHORT).show()
    }
}
