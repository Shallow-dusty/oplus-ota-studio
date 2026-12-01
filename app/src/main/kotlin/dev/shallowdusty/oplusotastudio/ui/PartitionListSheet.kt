package dev.shallowdusty.oplusotastudio.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.shallowdusty.oplusotastudio.R
import dev.shallowdusty.oplusotastudio.ota.PayloadPartition

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PartitionListSheet(
    state: HomeState,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onExtract: (PayloadPartition) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    var filter by rememberSaveable { mutableStateOf("") }
    val partitions = remember(state.manifest, filter) {
        state.manifest?.partitions.orEmpty().filter { it.name.contains(filter.trim(), ignoreCase = true) }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.86f).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.partitions), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.search_partitions)) }, singleLine = true)
            when {
                state.loadingPartitions -> LinearProgressIndicator(Modifier.fillMaxWidth())
                state.partitionsFailed -> {
                    Text(stringResource(R.string.partitions_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                }
                partitions.isEmpty() -> Text(stringResource(R.string.no_partitions))
            }
            state.extracting?.let { progress ->
                if (progress.total > 0 && progress.done < progress.total) {
                    LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total }, Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                val label = if (progress.total > 0 && progress.done == progress.total) R.string.verifying
                else R.string.extracting_partition
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(label, progress.name), Modifier.weight(1f))
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                }
            }
            state.extractionMessage?.let { Text(it.text()) }
            state.saved?.let {
                Text(stringResource(R.string.partition_saved, it.path), color = MaterialTheme.colorScheme.primary)
            }
            LazyColumn(Modifier.weight(1f)) {
                items(partitions) { partition ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(partition.name, style = MaterialTheme.typography.titleMedium)
                            val size = partition.size?.let { Formatter.formatShortFileSize(context, it) }
                                ?: stringResource(R.string.unknown_size)
                            Text(size, style = MaterialTheme.typography.bodySmall)
                            val sha = partition.sha256
                            if (sha == null) Text(stringResource(R.string.partition_missing_hash))
                            else Text(stringResource(R.string.sha_prefix, sha.take(12)), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { onExtract(partition) },
                            enabled = state.extracting == null && partition.sha256 != null && (partition.size ?: 0) > 0) {
                            Text(stringResource(R.string.extract_partition))
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
