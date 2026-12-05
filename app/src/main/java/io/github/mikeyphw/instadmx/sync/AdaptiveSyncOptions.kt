package io.github.mikeyphw.instadmx.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.goldrift.instadm.R

@Composable
internal fun AdaptiveSyncOptions(value: AdaptiveSyncSettings, onChange: (AdaptiveSyncSettings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        IntervalOptions(R.string.instadmx_sync_standby, AdaptiveSyncSettings.standbyChoices, value.standbyMinutes) {
            onChange(value.copy(standbyMinutes = it))
        }
        IntervalOptions(R.string.instadmx_sync_quiet, AdaptiveSyncSettings.quietChoices, value.quietMinutes) {
            onChange(value.copy(quietMinutes = it))
        }
        Text(stringResource(R.string.instadmx_sync_android_note), style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntervalOptions(label: Int, choices: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    FlowRow(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        choices.forEach { minutes ->
            FilterChip(
                selected = selected == minutes,
                onClick = { if (selected != minutes) onSelect(minutes) },
                label = { Text(stringResource(R.string.instadmx_sync_minutes, minutes)) },
                modifier = Modifier.semantics { role = Role.RadioButton },
            )
        }
    }
}
