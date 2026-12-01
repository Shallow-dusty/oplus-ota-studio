package dev.shallowdusty.oplusotastudio.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shallowdusty.oplusotastudio.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpdateLogSheet(state: HomeState, onClose: () -> Unit, onBrowser: (String) -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.82f).padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SheetHeader(R.drawable.ic_note, stringResource(R.string.update_log), stringResource(R.string.log_subtitle), onClose)
            state.update?.versionName?.let { StatusBadge(it) }
            Surface(
                Modifier.fillMaxWidth().weight(1f), shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when {
                        state.logLoading -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(stringResource(R.string.log_loading), style = MaterialTheme.typography.bodyMedium)
                        }
                        state.logFailed -> Text(stringResource(R.string.log_failed), color = MaterialTheme.colorScheme.error)
                        else -> SelectionContainer {
                            Text(state.logText.orEmpty(), style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 23.sp))
                        }
                    }
                }
            }
            state.update?.panelUrl?.let { url ->
                OutlinedButton(onClick = { onBrowser(url) }, modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium) {
                    GlyphLabel(R.drawable.ic_external, stringResource(R.string.open_browser))
                }
            }
        }
    }
}
