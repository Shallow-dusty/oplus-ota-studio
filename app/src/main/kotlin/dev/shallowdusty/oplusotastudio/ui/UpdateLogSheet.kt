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
import dev.shallowdusty.oplusotastudio.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpdateLogSheet(state: HomeState, onClose: () -> Unit, onBrowser: (String) -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.update_log), style = MaterialTheme.typography.titleLarge)
            when {
                state.logLoading -> CircularProgressIndicator()
                state.logFailed -> Text(stringResource(R.string.log_failed))
                else -> SelectionContainer { Text(state.logText.orEmpty()) }
            }
            state.update?.panelUrl?.let { url ->
                TextButton(onClick = { onBrowser(url) }) { Text(stringResource(R.string.open_browser)) }
            }
        }
    }
}
