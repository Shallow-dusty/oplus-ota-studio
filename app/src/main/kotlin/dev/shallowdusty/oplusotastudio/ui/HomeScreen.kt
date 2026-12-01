package dev.shallowdusty.oplusotastudio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.shallowdusty.oplusotastudio.R
import dev.shallowdusty.oplusotastudio.ota.OtaQueryRequest
import dev.shallowdusty.oplusotastudio.ota.OtaRegion
import dev.shallowdusty.oplusotastudio.ota.UpdateMode
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: HomeViewModel, enqueueDownload: (String, String, Int) -> Long) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var about by rememberSaveable { mutableStateOf(false) }
    val aboutLabel = stringResource(R.string.about)
    fun notify(id: Int) {
        scope.launch { snackbar.showSnackbar(resources.getString(id)) }
    }
    fun browser(url: String) {
        if (!openBrowser(context, url)) notify(R.string.browser_failed)
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.app_name)) }, actions = {
                IconButton(onClick = { about = true }, modifier = Modifier.semantics { contentDescription = aboutLabel }) {
                    Text("ⓘ", style = MaterialTheme.typography.titleLarge)
                }
            })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            QueryCard(state.form, state.querying, state.extracting != null, vm::editForm, vm::identifyDevice, vm::query)
            if (state.history.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.history), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = vm::clearHistory) { Text(stringResource(R.string.clear_history)) }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.history) { entry ->
                        AssistChip(
                            onClick = { vm.selectHistory(entry) },
                            enabled = !state.querying,
                            label = { Text(stringResource(R.string.history_entry, entry.otaVersion, entry.region.name,
                                stringResource(if (entry.mode == UpdateMode.Stable) R.string.stable else R.string.taste))) },
                        )
                    }
                }
            }
            if (state.historyFailed) Text(stringResource(R.string.history_failed), color = MaterialTheme.colorScheme.error)
            state.queryMessage?.let { Text(it.text()) }
            ResultCard(
                state, vm::selectPacket, vm::showPartitions, vm::showLog,
                onCopy = {
                    runCatching {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText(resources.getString(R.string.copy_link), it))
                    }.onSuccess { notify(R.string.copied) }.onFailure { notify(R.string.copy_failed) }
                },
                onDownload = { url ->
                    val result = runCatching { enqueueDownload(url, state.resultVersion, state.selectedPacket) }
                    when {
                        (result.getOrNull() ?: -1L) > 0 -> notify(R.string.download_queued)
                        openBrowser(context, url) -> notify(R.string.download_fallback)
                        else -> notify(R.string.download_failed)
                    }
                },
                onBrowser = ::browser,
            )
        }
    }
    if (about) {
        AlertDialog(
            onDismissRequest = { about = false },
            title = { Text(aboutLabel) },
            text = { Text(stringResource(R.string.about_body)) },
            confirmButton = { TextButton(onClick = { about = false }) { Text(stringResource(R.string.close)) } },
        )
    }
    if (state.logOpen) UpdateLogSheet(state, vm::hideLog, ::browser)
    if (state.partitionsOpen) PartitionListSheet(state, vm::hidePartitions, vm::showPartitions, vm::extract, vm::cancelExtraction)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueryCard(
    form: OtaQueryRequest,
    querying: Boolean,
    extracting: Boolean,
    edit: ((OtaQueryRequest) -> OtaQueryRequest) -> Unit,
    identifyDevice: () -> Unit,
    onQuery: () -> Unit,
) {
    var advanced by rememberSaveable { mutableStateOf(false) }
    var regionMenu by remember { mutableStateOf(false) }
    val regionNames = stringArrayResource(R.array.region_names)
    val enabled = !querying
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.lookup), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                form.otaVersion, { value -> edit { it.copy(otaVersion = value) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ota_version)) },
                singleLine = true, enabled = enabled,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = identifyDevice, enabled = enabled) { Text(stringResource(R.string.detect_device)) }
                TextButton(onClick = { edit { it.copy(otaVersion = "", model = "") } }, enabled = enabled) {
                    Text(stringResource(R.string.clear_version))
                }
            }
            Box {
                OutlinedButton(onClick = { regionMenu = true }, enabled = enabled) {
                    Text(stringResource(R.string.region_option, regionNames[form.region.ordinal], form.region.name))
                }
                DropdownMenu(expanded = regionMenu, onDismissRequest = { regionMenu = false }) {
                    OtaRegion.entries.forEach { region ->
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.region_option, regionNames[region.ordinal], region.name)) },
                            onClick = {
                                regionMenu = false
                                edit { it.copy(region = region) }
                            },
                        )
                    }
                }
            }

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                UpdateMode.entries.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = form.mode == mode, onClick = { edit { it.copy(mode = mode) } },
                        enabled = enabled, shape = SegmentedButtonDefaults.itemShape(index, UpdateMode.entries.size),
                    ) { Text(stringResource(if (mode == UpdateMode.Stable) R.string.stable else R.string.taste)) }
                }
            }

            TextButton(onClick = { advanced = !advanced }) {
                Text(stringResource(if (advanced) R.string.hide_advanced else R.string.show_advanced))
            }
            if (advanced) {
                val inferred = remember(form) { runCatching { form.normalized().model }.getOrDefault("") }
                OutlinedTextField(
                    form.model, { v -> edit { it.copy(model = v) } }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.model)) },
                    placeholder = { Text(inferred.ifBlank { stringResource(R.string.auto_model) }) },
                    singleLine = true, enabled = enabled,
                )
                OutlinedTextField(
                    form.nvCarrier, { v -> edit { it.copy(nvCarrier = v) } }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.carrier)) },
                    placeholder = { Text(form.region.defaultCarrierId) }, singleLine = true, enabled = enabled,
                )
                OutlinedTextField(
                    form.imei, { v -> edit { it.copy(imei = v.filter { c -> c in '0'..'9' }.take(16)) } },
                    Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.imei)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    supportingText = { Text(stringResource(R.string.imei_hint)) },
                    singleLine = true, enabled = enabled,
                )
            }
            Button(onClick = onQuery, enabled = enabled && !extracting && form.otaVersion.isNotBlank(),
                modifier = Modifier.fillMaxWidth()) {
                if (querying) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(stringResource(if (querying) R.string.querying else R.string.query))
            }
        }
    }
}

@Composable
internal fun UiMessage.text(): String = stringResource(res, *args.toTypedArray())

private fun openBrowser(context: Context, value: String): Boolean {
    val url = value.toHttpUrlOrNull() ?: return false
    return runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toString().toUri())) }.isSuccess
}
