package dev.shallowdusty.oplusotastudio.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
    var filter by rememberSaveable { mutableStateOf("") }
    val partitions = remember(state.manifest, filter) {
        state.manifest?.partitions.orEmpty().filter { it.name.contains(filter.trim(), ignoreCase = true) }
    }
    val canExtract = state.extracting == null
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = scheme.surface,
    ) {
        val focus = LocalFocusManager.current
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.86f).padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SheetHeader(R.drawable.ic_layers, stringResource(R.string.partitions), stringResource(R.string.partition_subtitle), onClose)
            if (state.manifest != null) {
                OutlinedTextField(
                    filter, { filter = it }, Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.search_partitions)) },
                    leadingIcon = { Glyph(R.drawable.ic_search) },
                    trailingIcon = if (filter.isNotEmpty()) {{
                        IconButton(onClick = { filter = "" }) { Glyph(R.drawable.ic_close, description = stringResource(R.string.clear_version)) }
                    }} else null,
                    singleLine = true, shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                )
                StatusBadge(pluralStringResource(R.plurals.partition_count, partitions.size, partitions.size))
            }
            when {
                state.loadingPartitions -> StudioPanel {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.partition_loading), style = MaterialTheme.typography.bodyMedium)
                }
                state.partitionsFailed -> StudioPanel {
                    Text(stringResource(R.string.partitions_failed), color = scheme.error)
                    TextButton(onClick = onRetry) { GlyphLabel(R.drawable.ic_refresh, stringResource(R.string.retry)) }
                }
                partitions.isEmpty() -> Text(stringResource(R.string.no_partitions), color = scheme.onSurfaceVariant)
            }
            state.extracting?.let { progress ->
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = scheme.primaryContainer,
                    contentColor = scheme.onPrimaryContainer) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (progress.total > 0 && progress.done < progress.total) {
                            LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
                        } else LinearProgressIndicator(Modifier.fillMaxWidth())
                        val label = if (progress.total > 0 && progress.done == progress.total) R.string.verifying else R.string.extracting_partition
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(label, progress.name), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                        }
                    }
                }
            }
            state.extractionMessage?.let {
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                    color = if (it.res == R.string.extraction_cancelled) scheme.surfaceContainer else scheme.errorContainer,
                    contentColor = if (it.res == R.string.extraction_cancelled) scheme.onSurfaceVariant else scheme.onErrorContainer) {
                    Text(it.text(), Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            state.saved?.let { saved ->
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = scheme.primaryContainer,
                    contentColor = scheme.onPrimaryContainer) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Glyph(R.drawable.ic_check)
                        Text(stringResource(R.string.partition_saved, saved.path), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                items(partitions) { partition ->
                    PartitionRow(partition, canExtract) { focus.clearFocus(); onExtract(partition) }
                }
            }
        }
    }
}

@Composable
private fun PartitionRow(partition: PayloadPartition, enabled: Boolean, onExtract: () -> Unit) {
    val context = LocalContext.current
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            IconTile(R.drawable.ic_layers, size = 34.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(partition.name, style = MaterialTheme.typography.titleSmall)
                val size = partition.size?.let { Formatter.formatShortFileSize(context, it) } ?: stringResource(R.string.unknown_size)
                val sha = partition.sha256
                Text(size, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (sha == null) Text(stringResource(R.string.partition_missing_hash), style = MaterialTheme.typography.bodySmall)
                else MonoText(stringResource(R.string.sha_prefix, sha.take(12)))
            }
            FilledTonalButton(
                onClick = onExtract, enabled = enabled && partition.sha256 != null && (partition.size ?: 0) > 0,
                shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 12.dp),
            ) { Text(stringResource(R.string.extract_partition)) }
        }
    }
}
