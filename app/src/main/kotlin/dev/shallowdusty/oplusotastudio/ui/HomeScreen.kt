package dev.shallowdusty.oplusotastudio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.shallowdusty.oplusotastudio.R
import dev.shallowdusty.oplusotastudio.ota.OtaQueryRequest
import dev.shallowdusty.oplusotastudio.ota.OtaRegion
import dev.shallowdusty.oplusotastudio.ota.UpdateMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: HomeViewModel,
    enqueueDownload: (String, String, Int) -> Long,
    dynamicColors: Boolean,
    onDynamicColors: (Boolean) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var about by rememberSaveable { mutableStateOf(false) }
    val hasUpdate = state.update != null
    LaunchedEffect(hasUpdate) {
        if (hasUpdate) list.animateScrollToItem(2, -12)
    }
    fun notify(id: Int) {
        scope.launch { snackbar.showSnackbar(resources.getString(id)) }
    }
    fun browser(url: String) {
        if (!openBrowser(context, url)) notify(R.string.browser_failed)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painterResource(R.drawable.ic_launcher_foreground), null,
                            Modifier.size(32.dp).clip(MaterialTheme.shapes.small).background(colorResource(R.color.launcher_background)),
                        )
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
                    }
                },
                actions = { IconButton(onClick = { about = true }) {
                    Glyph(R.drawable.ic_info, description = stringResource(R.string.about))
                } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                state = list, modifier = Modifier.widthIn(max = 620.dp).fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(key = "intro") { StudioHero() }
                item(key = "query") {
                    QueryCard(state, vm::editForm, vm::identifyDevice, vm::query)
                }
                if (hasUpdate) item(key = "result") {
                    ResultCard(
                        state, vm::selectPacket, vm::showPartitions, vm::showLog,
                        onCopy = { url ->
                            runCatching {
                                context.getSystemService(ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText(resources.getString(R.string.copy_link), url))
                            }.onSuccess { notify(R.string.copied) }.onFailure { notify(R.string.copy_failed) }
                        },
                        onDownload = { url ->
                            scope.launch {
                                val id = withContext(Dispatchers.IO) {
                                    runCatching { enqueueDownload(url, state.resultVersion, state.selectedPacket) }.getOrNull()
                                }
                                when {
                                    (id ?: -1L) > 0 -> notify(R.string.download_queued)
                                    openBrowser(context, url) -> notify(R.string.download_fallback)
                                    else -> notify(R.string.download_failed)
                                }
                            }
                        },
                        onBrowser = ::browser,
                    )
                }
                if (state.history.isNotEmpty() || state.historyFailed) item(key = "history") {
                    StudioPanel {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            IconTile(R.drawable.ic_history)
                            Text(stringResource(R.string.history), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = vm::clearHistory) { Text(stringResource(R.string.clear_history)) }
                        }
                        if (state.historyFailed) Text(stringResource(R.string.history_failed), color = MaterialTheme.colorScheme.error)
                        if (state.history.isNotEmpty()) {
                            Text(stringResource(R.string.recent_hint), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(state.history) { entry ->
                                    OutlinedCard(onClick = {
                                        vm.selectHistory(entry)
                                        scope.launch { list.animateScrollToItem(1, -8) }
                                    }, enabled = !state.querying, modifier = Modifier.width(228.dp)) {
                                        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(entry.otaVersion, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace))
                                            val mode = stringResource(if (entry.mode == UpdateMode.Stable) R.string.stable else R.string.taste)
                                            Text(stringResource(R.string.history_entry_meta, entry.region.name, mode),
                                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (about) {
        AlertDialog(
            onDismissRequest = { about = false },
            icon = { IconTile(R.drawable.ic_info) },
            title = { Text(stringResource(R.string.app_name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusBadge(stringResource(R.string.unofficial))
                    Text(stringResource(R.string.about_body))
                    if (android.os.Build.VERSION.SDK_INT >= 31) {
                        HorizontalDivider()
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(stringResource(R.string.dynamic_colors), Modifier.weight(1f))
                            Switch(checked = dynamicColors, onCheckedChange = onDynamicColors)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { about = false }) { Text(stringResource(R.string.close)) } },
        )
    }
    if (state.logOpen) UpdateLogSheet(state, vm::hideLog, ::browser)
    if (state.partitionsOpen) PartitionListSheet(state, vm::hidePartitions, vm::showPartitions, vm::extract, vm::cancelExtraction)
}

@Composable
private fun StudioHero() {
    val mint = Color(0xFFA8EBCE)
    val background = Brush.linearGradient(listOf(Color(0xFF13282C), Color(0xFF184337)))
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(background),
    ) {
        val showArt = maxWidth >= 285.dp
        if (showArt) Image(
            painterResource(R.drawable.ota_hero), null,
            Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).width(116.dp).height(138.dp),
            contentScale = ContentScale.Fit,
        )
        Column(
            Modifier.fillMaxWidth().padding(start = 19.dp, end = if (showArt) 106.dp else 16.dp, top = 19.dp, bottom = 19.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.hero_title), color = Color(0xFFF1FCF7), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.hero_description), color = Color(0xFFD5E8DF), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(3.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusBadge(stringResource(R.string.hero_regions), Color(0xFF285043), mint)
                StatusBadge(stringResource(R.string.hero_channels), Color(0xFF285043), mint)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueryCard(
    state: HomeState,
    edit: ((OtaQueryRequest) -> OtaQueryRequest) -> Unit,
    identifyDevice: () -> Unit,
    onQuery: () -> Unit,
) {
    val form = state.form
    val focus = LocalFocusManager.current
    var advanced by rememberSaveable { mutableStateOf(false) }
    var regionMenu by remember { mutableStateOf(false) }
    val regionNames = stringArrayResource(R.array.region_names)
    val scheme = MaterialTheme.colorScheme
    val enabled = !state.querying
    val canSubmit = enabled && state.extracting == null && form.otaVersion.isNotBlank()
    fun submit() {
        if (canSubmit) {
            focus.clearFocus()
            onQuery()
        }
    }
    StudioPanel {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(R.drawable.ic_search, size = 44.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.lookup), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.query_subtitle), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        OutlinedTextField(
            value = form.otaVersion, onValueChange = { value -> edit { it.copy(otaVersion = value) } },
            modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.ota_version)) },
            singleLine = true, enabled = enabled, shape = MaterialTheme.shapes.medium,
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
            trailingIcon = if (form.otaVersion.isNotBlank()) {{
                IconButton(onClick = { edit { it.copy(otaVersion = "", model = "") } }, enabled = enabled) {
                    Glyph(R.drawable.ic_close, description = stringResource(R.string.clear_version), size = 18.dp)
                }
            }} else null,
        )
        TextButton(onClick = { focus.clearFocus(); identifyDevice() }, enabled = enabled,
            contentPadding = PaddingValues(horizontal = 8.dp)) {
            GlyphLabel(R.drawable.ic_detect, stringResource(R.string.detect_device))
        }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(stringResource(R.string.query_region), style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            Box(Modifier.fillMaxWidth()) {
                TonalRegionButton(
                    stringResource(R.string.region_option, regionNames[form.region.ordinal], form.region.name), enabled,
                    onClick = { regionMenu = true },
                )
                DropdownMenu(expanded = regionMenu, onDismissRequest = { regionMenu = false }) {
                    OtaRegion.entries.forEach { region ->
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.region_option, regionNames[region.ordinal], region.name)) },
                            trailingIcon = if (region == form.region) {{ Glyph(R.drawable.ic_check, size = 16.dp) }} else null,
                            onClick = { regionMenu = false; edit { it.copy(region = region) } },
                        )
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(R.string.query_channel), style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                UpdateMode.entries.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = form.mode == mode, onClick = { edit { it.copy(mode = mode) } },
                        enabled = enabled, shape = SegmentedButtonDefaults.itemShape(index, UpdateMode.entries.size),
                    ) { Text(stringResource(if (mode == UpdateMode.Stable) R.string.stable else R.string.taste)) }
                }
            }
        }
        AnimatedVisibility(advanced) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val inferred = remember(form) { runCatching { form.normalized().model }.getOrDefault("") }
                OutlinedTextField(
                    form.model, { v -> edit { it.copy(model = v) } }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.model)) },
                    placeholder = { Text(inferred.ifBlank { stringResource(R.string.auto_model) }) }, singleLine = true,
                    enabled = enabled, shape = MaterialTheme.shapes.medium, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                )
                OutlinedTextField(
                    form.nvCarrier, { v -> edit { it.copy(nvCarrier = v) } }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.carrier)) }, placeholder = { Text(form.region.defaultCarrierId) },
                    singleLine = true, enabled = enabled, shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                )
                OutlinedTextField(
                    form.imei, { v -> edit { it.copy(imei = v.filter { c -> c in '0'..'9' }.take(16)) } },
                    Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.imei)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    supportingText = { Text(stringResource(R.string.imei_hint)) }, singleLine = true, enabled = enabled,
                    shape = MaterialTheme.shapes.medium,
                )
            }
        }
        Button(onClick = ::submit, enabled = canSubmit, shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            if (state.querying) {
                CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.querying))
            } else GlyphLabel(R.drawable.ic_search, stringResource(R.string.query))
        }
        TextButton(
            onClick = { focus.clearFocus(); advanced = !advanced },
            modifier = Modifier.align(Alignment.CenterHorizontally), contentPadding = PaddingValues(horizontal = 10.dp),
        ) {
            GlyphLabel(R.drawable.ic_settings, stringResource(if (advanced) R.string.hide_advanced else R.string.show_advanced))
        }
        state.queryMessage?.let { message ->
            val success = message.res == R.string.no_update
            Surface(
                shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
                color = if (success) scheme.secondaryContainer else scheme.errorContainer,
                contentColor = if (success) scheme.onSecondaryContainer else scheme.onErrorContainer,
            ) {
                Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Glyph(if (success) R.drawable.ic_check else R.drawable.ic_info)
                    Text(message.text(), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun TonalRegionButton(title: String, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalButton(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled,
        shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 13.dp)) {
        Glyph(R.drawable.ic_region)
        Spacer(Modifier.width(10.dp))
        Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Glyph(R.drawable.ic_chevron, size = 18.dp)
    }
}

@Composable
internal fun UiMessage.text(): String = stringResource(res, *args.toTypedArray())

private fun openBrowser(context: Context, value: String): Boolean {
    val url = value.toHttpUrlOrNull() ?: return false
    return runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toString().toUri())) }.isSuccess
}
