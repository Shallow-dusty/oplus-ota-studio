package dev.shallowdusty.oplusotastudio.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.shallowdusty.oplusotastudio.R
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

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
    val resolved = state.resolved
    val expiresAt = resolved?.expiresAt
    val now by produceState(Instant.now(), expiresAt) {
        if (expiresAt != null) {
            while (true) {
                value = Instant.now()
                delay(15_000)
            }
        }
    }
    val expired = expiresAt?.let { !it.isAfter(now) } == true
    val expiring = !expired && expiresAt?.let { Duration.between(now, it) <= Duration.ofMinutes(10) } == true
    val usable = resolved != null && !expired
    val busy = state.extracting != null
    val manifestTime = state.manifest?.maxTimestamp?.takeIf { it in 1..253402300799L }?.let(Instant::ofEpochSecond)

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(update.versionName ?: stringResource(R.string.result), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.ota_version_value, state.resultVersion))
            update.osVersion?.let { Text(stringResource(R.string.os_version, it)) }
            update.androidVersion?.let { Text(stringResource(R.string.android_version, it)) }
            (state.metadata?.securityPatch ?: update.securityPatch ?: state.manifest?.securityPatchLevel)?.let {
                Text(stringResource(R.string.security_patch, it))
            }
            update.publishedTime?.let { Text(stringResource(R.string.published_time, it.displayTime())) }
            (state.metadata?.buildTime ?: manifestTime)?.let { Text(stringResource(R.string.build_time, it.displayTime())) }
            HorizontalDivider()
            Text(stringResource(R.string.components), style = MaterialTheme.typography.titleMedium)
            update.components.forEachIndexed { index, packet ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    RadioButton(
                        selected = state.selectedPacket == index, onClick = { onResolve(index) },
                        enabled = !busy && packet.downloadUrl != null,
                    )
                    Column(Modifier.weight(1f)) {
                        val title = if (index == 0) stringResource(R.string.primary_packet)
                        else stringResource(R.string.component_packet, index + 1)
                        Text(title)
                        val details = listOfNotNull(packet.id, packet.type, packet.size?.let {
                            Formatter.formatShortFileSize(context, it)
                        }).joinToString(" · ")
                        if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            update.components.getOrNull(state.selectedPacket)?.md5?.let { Text(stringResource(R.string.md5, it)) }
            HorizontalDivider()
            if (state.resolving) LinearProgressIndicator(Modifier.fillMaxWidth())
            val linkStatus = when {
                state.resolving -> R.string.resolving
                state.resolveFailed -> R.string.resolve_failed
                expired -> R.string.link_expired
                expiring -> R.string.link_expiring
                usable -> R.string.link_ready
                else -> R.string.link_pending
            }
            Text(stringResource(linkStatus), style = MaterialTheme.typography.titleMedium)
            if (resolved != null) {
                SelectionContainer {
                    Text(resolved.url, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall)
                }
                expiresAt?.let { Text(stringResource(R.string.expires_at, it.displayTime())) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onResolve(state.selectedPacket) }, enabled = !state.resolving && !busy) {
                    Text(stringResource(R.string.resolve_again))
                }
                TextButton(onClick = { resolved?.let { onCopy(it.url) } }, enabled = usable) {
                    Text(stringResource(R.string.copy_link))
                }
                Button(onClick = { resolved?.let { onDownload(it.url) } }, enabled = usable) {
                    Text(stringResource(R.string.system_download))
                }
                TextButton(onClick = { resolved?.let { onBrowser(it.url) } }, enabled = usable) {
                    Text(stringResource(R.string.open_browser))
                }
                TextButton(onClick = onLog, enabled = update.panelUrl != null || update.descriptionText != null) {
                    Text(stringResource(R.string.update_log))
                }
                TextButton(onClick = onPartitions, enabled = usable || state.extracting != null) {
                    Text(stringResource(R.string.view_partitions))
                }
            }
        }
    }
}

private fun Instant.displayTime(): String =
    DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(this)
