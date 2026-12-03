package io.github.mikeyphw.instadmx.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.R
import io.github.mikeyphw.instadmx.integration.MediaCacheLimit
import com.goldrift.instadm.ui.settings.SettingActionRow
import com.goldrift.instadm.ui.settings.SettingsSectionHeader
import com.goldrift.instadm.ui.settings.SettingsTrailingPill
import io.github.mikeyphw.instadmx.appearance.AppearanceDraft
import io.github.mikeyphw.instadmx.appearance.AppearanceProfile
import io.github.mikeyphw.instadmx.appearance.ChatAppearanceSettings
import io.github.mikeyphw.instadmx.integration.ForkSettingsPort
import io.github.mikeyphw.instadmx.integration.ForkSettingsSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ForkAppearanceActions(
    val export: () -> Unit,
    val importProfile: () -> Unit,
    val reset: () -> Unit,
)

@Composable
internal fun rememberForkAppearanceActions(
    currentProfile: AppearanceProfile,
    onProfileChange: (AppearanceProfile) -> Unit,
): ForkAppearanceActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exportProfile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            val profile = currentProfile
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                        it.write(profile.encode().toByteArray(Charsets.UTF_8))
                    }
                }.isSuccess
            }
            Toast.makeText(context, if (ok) R.string.idmx_profile_saved else R.string.idmx_profile_error, Toast.LENGTH_SHORT).show()
        }
    }
    val importProfile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val profile = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        AppearanceProfile.decode(readBoundedUtf8(input, AppearanceProfile.MAX_BYTES))
                    }
                }.getOrNull()
            }
            if (profile != null) onProfileChange(profile)
            Toast.makeText(context, if (profile != null) R.string.idmx_profile_loaded else R.string.idmx_profile_error, Toast.LENGTH_SHORT).show()
        }
    }
    return ForkAppearanceActions(
        export = { exportProfile.launch("instadmx-appearance.txt") },
        importProfile = { importProfile.launch(arrayOf("text/plain", "application/octet-stream")) },
        reset = { onProfileChange(AppearanceProfile()) },
    )
}

/** Compose binding created once at the host screen, never in a lazy row. */
internal class ForkSettingsPresentation(
    private val snapshot: ForkSettingsSnapshot,
    private val applyDraft: (AppearanceDraft) -> Boolean,
    private val appearanceActions: ForkAppearanceActions,
    private val openCacheLimit: () -> Unit,
) {
    @OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
    fun forkAppearanceItems(
        scope: LazyListScope,
        installedVersion: String,
    ) = with(scope) {
        val profile = snapshot.appearance
        val appearanceRevision = snapshot.appearanceRevision
        val onApplyAppearanceDraft = applyDraft
        val actions = appearanceActions
        item(key = "instadmx") {
            SettingsSectionHeader(R.string.idmx_section)
        }
        item(key = "instadmx-build-info") {
            val context = LocalContext.current
            val upstreamVersion = remember(context) {
                runCatching {
                    context.assets.open("instadmx-upstream.json").bufferedReader().use {
                        org.json.JSONObject(it.readText()).getString("tag")
                    }
                }.getOrDefault(context.getString(R.string.idmx_unknown_upstream))
            }
            Text(
                text = stringResource(R.string.idmx_build_info, installedVersion, upstreamVersion),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Text(
                text = stringResource(R.string.idmx_capabilities),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        item(key = "instadmx-appearance") {
            ChatAppearanceSettings(profile, appearanceRevision, onApplyAppearanceDraft)
        }
        item(key = "instadmx-profile") {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                SettingActionRow(
                    onClick = { actions.export() },
                    icon = Icons.Rounded.Palette,
                    label = stringResource(R.string.idmx_profile_export),
                    supporting = stringResource(R.string.idmx_profile_export_hint),
                    shapes = ListItemDefaults.segmentedShapes(index = 0, count = 3),
                    trailing = {},
                )
                SettingActionRow(
                    onClick = { actions.importProfile() },
                    icon = Icons.Rounded.Sync,
                    label = stringResource(R.string.idmx_profile_import),
                    supporting = stringResource(R.string.idmx_profile_import_hint),
                    shapes = ListItemDefaults.segmentedShapes(index = 1, count = 3),
                    trailing = {},
                )
                SettingActionRow(
                    onClick = { actions.reset() },
                    icon = Icons.Rounded.Refresh,
                    label = stringResource(R.string.idmx_profile_reset),
                    supporting = stringResource(R.string.idmx_profile_reset_hint),
                    shapes = ListItemDefaults.segmentedShapes(index = 2, count = 3),
                    trailing = {},
                )
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    fun ForkCacheLimitSetting(shapes: ListItemShapes) {
        val limit = snapshot.mediaCacheLimit
        SettingActionRow(
            onClick = openCacheLimit,
            icon = Icons.Rounded.DeleteSweep,
            label = stringResource(R.string.instadmx_cache_limit),
            supporting = stringResource(R.string.instadmx_cache_limit_hint),
            shapes = shapes,
            trailing = { SettingsTrailingPill(stringResource(R.string.instadmx_cache_mib, limit.mebibytes)) },
        )
    }
}

@Composable
internal fun rememberForkSettingsPresentation(port: ForkSettingsPort): ForkSettingsPresentation {
    val snapshot = port.forkSnapshot
    val actions = rememberForkAppearanceActions(snapshot.appearance, port::setAppearanceProfile)
    val cacheAction = rememberForkCacheLimitAction(snapshot.mediaCacheLimit, port::setMediaCacheLimit)
    return ForkSettingsPresentation(snapshot, port::applyAppearanceDraft, actions, cacheAction)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun rememberForkCacheLimitAction(limit: MediaCacheLimit, onLimitChange: (MediaCacheLimit) -> Unit): () -> Unit {
    var chooseCacheLimit by remember { mutableStateOf(false) }
    if (chooseCacheLimit) {
        AlertDialog(
            onDismissRequest = { chooseCacheLimit = false },
            title = { Text(stringResource(R.string.instadmx_cache_limit)) },
            text = {
                Column {
                    MediaCacheLimit.entries.forEach { option ->
                        TextButton(onClick = {
                            onLimitChange(option)
                            chooseCacheLimit = false
                        }) {
                            Text(stringResource(R.string.instadmx_cache_mib, option.mebibytes))
                            if (option == limit) {
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.Rounded.Check, contentDescription = stringResource(R.string.instadmx_cache_selected))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chooseCacheLimit = false }) { Text(stringResource(R.string.instadmx_export_cancel)) } },
        )
    }

    return { chooseCacheLimit = true }
}
