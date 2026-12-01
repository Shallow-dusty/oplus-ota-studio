package dev.shallowdusty.oplusotastudio.ui

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.shallowdusty.oplusotastudio.R
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun ResultCard(
    state: HomeState,
    onResolve: (Int) -> Unit,
    onPartitions: () -> Unit,
    onLog: () -> Unit,
    onCopy: (String) -> Unit,
    onDownload: (String) -> Unit,
    onBrowser: (String) -> Unit,
) {
    val update = state.update ?: return
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val resolved = state.resolved
    val expiresAt = resolved?.expiresAt
    val now by produceState(Instant.now(), expiresAt) {
        if (expiresAt != null) {
            while (true) {
                value = Instant.now()
                delay(5_000)
            }
        }
    }
    val expired = expiresAt?.let { !it.isAfter(now) } == true
    val expiring = !expired && expiresAt?.let { Duration.between(now, it) <= Duration.ofMinutes(2) } == true
    val usable = resolved != null && !expired
    val busy = state.extracting != null
    val manifestTime = state.manifest?.maxTimestamp?.takeIf { it in 1..253402300799L }?.let(Instant::ofEpochSecond)
    val packet = update.components.getOrNull(state.selectedPacket)
    val versionLabel = update.versionName ?: state.resultVersion
    val regionSuffix = FirmwareRegionSuffix.find(versionLabel)
    val versionTitle = regionSuffix?.let { versionLabel.substring(0, it.range.first).trimEnd() }
        ?.takeIf(String::isNotEmpty) ?: versionLabel
    val os = update.osVersion?.takeIf { it.isNotBlank() }
    val android = update.androidVersion?.takeIf { it.isNotBlank() }?.let {
        if (it.startsWith("Android", ignoreCase = true)) it else "Android $it"
    }
    val size = packet?.size?.let { Formatter.formatShortFileSize(context, it) }
    var details by rememberSaveable(state.resultVersion) { mutableStateOf(false) }
    var showUrl by rememberSaveable { mutableStateOf(false) }
    val directUrl = resolved?.url
    LaunchedEffect(directUrl) { showUrl = false }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StudioPanel {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTile(R.drawable.ic_layers, size = 32.dp)
                Text(stringResource(R.string.available_update), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall, color = scheme.primary)
                regionSuffix?.groupValues?.get(1)?.let {
                    StatusBadge(it, scheme.primaryContainer, scheme.onPrimaryContainer)
                }
            }
            Text(versionTitle, style = MaterialTheme.typography.headlineSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOfNotNull(os, android, size).forEach { StatusBadge(it) }
            }
            if (update.components.size > 1) {
                Text(stringResource(R.string.components), style = MaterialTheme.typography.titleSmall)
                update.components.forEachIndexed { index, component ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = index == state.selectedPacket, onClick = { onResolve(index) },
                            enabled = !busy && component.downloadUrl != null)
                        Column(Modifier.weight(1f)) {
                            Text(if (index == 0) stringResource(R.string.primary_packet)
                                else stringResource(R.string.component_packet, index + 1))
                            val model = listOfNotNull(component.type, component.size?.let { Formatter.formatShortFileSize(context, it) })
                            if (model.isNotEmpty()) MonoText(model.joinToString(" · "))
                        }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onPartitions, enabled = usable || busy, shape = MaterialTheme.shapes.medium,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) { GlyphLabel(R.drawable.ic_layers, stringResource(R.string.view_partitions)) }
                OutlinedButton(
                    onClick = onLog, enabled = update.panelUrl != null || update.descriptionText != null,
                    shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 12.dp),
                ) { GlyphLabel(R.drawable.ic_note, stringResource(R.string.update_log)) }
            }
            HorizontalDivider(color = scheme.outlineVariant)
            TextButton(
                onClick = { details = !details }, contentPadding = PaddingValues(horizontal = 2.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.firmware_details), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Glyph(R.drawable.ic_chevron, Modifier.rotate(if (details) 180f else 0f), size = 17.dp)
            }
            AnimatedVisibility(details) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    MonoText(stringResource(R.string.ota_version_value, state.resultVersion))
                    (state.metadata?.securityPatch ?: update.securityPatch ?: state.manifest?.securityPatchLevel)?.let {
                        Text(stringResource(R.string.security_patch, it), style = MaterialTheme.typography.bodyMedium)
                    }
                    update.publishedTime?.let { Text(stringResource(R.string.published_time, it.displayTime()), style = MaterialTheme.typography.bodyMedium) }
                    (state.metadata?.buildTime ?: manifestTime)?.let {
                        Text(stringResource(R.string.build_time, it.displayTime()), style = MaterialTheme.typography.bodyMedium)
                    }
                    packet?.id?.let { MonoText(it) }
                    packet?.md5?.let { MonoText(stringResource(R.string.md5, it)) }
                }
            }
        }

        StudioPanel {
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTile(R.drawable.ic_download, size = 32.dp)
                Text(stringResource(R.string.link_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { onResolve(state.selectedPacket) }, enabled = !state.resolving && !busy) {
                    Glyph(R.drawable.ic_refresh, description = stringResource(R.string.resolve_again))
                }
            }
            if (state.resolving) LinearProgressIndicator(Modifier.fillMaxWidth())
            val linkStatus = when {
                state.resolving -> R.string.resolving
                state.resolveFailed -> R.string.resolve_failed
                expired -> R.string.link_expired
                expiring -> R.string.link_expiring
                usable -> R.string.link_ready
                else -> R.string.link_pending
            }
            val (container, content) = when {
                state.resolveFailed -> scheme.errorContainer to scheme.onErrorContainer
                expired || expiring -> scheme.tertiaryContainer to scheme.onTertiaryContainer
                usable -> scheme.primaryContainer to scheme.onPrimaryContainer
                else -> scheme.secondaryContainer to scheme.onSecondaryContainer
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                StatusBadge(stringResource(linkStatus), container, content)
                expiresAt?.let {
                    Text(stringResource(R.string.expires_at, it.displayTime()), Modifier.align(Alignment.CenterVertically),
                        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
            }
            if (directUrl == null) {
                Text(stringResource(R.string.link_not_ready), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            } else {
                val host = directUrl.toHttpUrlOrNull()?.host ?: stringResource(R.string.link_title)
                Surface(
                    onClick = { showUrl = !showUrl },
                    modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = scheme.surfaceContainer,
                ) {
                    Row(
                        Modifier.heightIn(min = 48.dp).padding(horizontal = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Text(host, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                        Glyph(R.drawable.ic_chevron, Modifier.rotate(if (showUrl) 180f else 0f),
                            description = stringResource(if (showUrl) R.string.link_hide_url else R.string.link_show_url), size = 17.dp)
                    }
                }
                AnimatedVisibility(showUrl) {
                    SelectionContainer {
                        MonoText(directUrl, Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp))
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = { directUrl?.let(onDownload) }, enabled = usable,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) { GlyphLabel(R.drawable.ic_download, stringResource(R.string.system_download)) }
                FilledTonalIconButton(onClick = { directUrl?.let(onCopy) }, enabled = usable, modifier = Modifier.size(48.dp),
                    shape = MaterialTheme.shapes.medium) {
                    Glyph(R.drawable.ic_copy, description = stringResource(R.string.copy_link))
                }
                FilledTonalIconButton(onClick = { directUrl?.let(onBrowser) }, enabled = usable, modifier = Modifier.size(48.dp),
                    shape = MaterialTheme.shapes.medium) {
                    Glyph(R.drawable.ic_external, description = stringResource(R.string.open_browser))
                }
            }
        }
    }
}

// Keep a short build-region suffix together rather than wrapping a lone closing parenthesis.
private val FirmwareRegionSuffix = Regex("""\s*\(([A-Z]{2}\d[A-Z0-9]*)\)$""")

private fun Instant.displayTime(): String =
    DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(this)
