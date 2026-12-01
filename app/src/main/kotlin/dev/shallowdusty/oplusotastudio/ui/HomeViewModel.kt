package dev.shallowdusty.oplusotastudio.ui

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.shallowdusty.oplusotastudio.R
import dev.shallowdusty.oplusotastudio.data.HistoryEntry
import dev.shallowdusty.oplusotastudio.data.QueryHistoryStore
import dev.shallowdusty.oplusotastudio.data.SavedPartition
import dev.shallowdusty.oplusotastudio.ota.HttpRangeReader
import dev.shallowdusty.oplusotastudio.ota.OtaComponentPacket
import dev.shallowdusty.oplusotastudio.ota.OtaLookupOutcome
import dev.shallowdusty.oplusotastudio.ota.OtaLookupOutcome.Error.Kind
import dev.shallowdusty.oplusotastudio.ota.OtaMetadata
import dev.shallowdusty.oplusotastudio.ota.OtaMetadataReader
import dev.shallowdusty.oplusotastudio.ota.OtaQueryRequest
import dev.shallowdusty.oplusotastudio.ota.OtaUpdateResponse
import dev.shallowdusty.oplusotastudio.ota.PartitionExtractionException
import dev.shallowdusty.oplusotastudio.ota.PartitionExtractor
import dev.shallowdusty.oplusotastudio.ota.PayloadManifest
import dev.shallowdusty.oplusotastudio.ota.PayloadManifestParser
import dev.shallowdusty.oplusotastudio.ota.PayloadPartition
import dev.shallowdusty.oplusotastudio.ota.RemoteZipReader
import dev.shallowdusty.oplusotastudio.ota.ResolvedDownloadUrl
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiMessage(@StringRes val res: Int, val args: List<String> = emptyList())
data class ExtractionProgress(val name: String, val done: Int = 0, val total: Int = 0)

data class HomeState(
    val form: OtaQueryRequest,
    val history: List<HistoryEntry> = emptyList(),
    val querying: Boolean = false,
    val queryMessage: UiMessage? = null,
    val historyFailed: Boolean = false,
    val update: OtaUpdateResponse? = null,
    val resultVersion: String = "",
    val selectedPacket: Int = 0,
    val resolving: Boolean = false,
    val resolved: ResolvedDownloadUrl? = null,
    val resolveFailed: Boolean = false,
    val metadata: OtaMetadata? = null,
    val partitionsOpen: Boolean = false,
    val loadingPartitions: Boolean = false,
    val manifest: PayloadManifest? = null,
    val partitionsFailed: Boolean = false,
    val extracting: ExtractionProgress? = null,
    val extractionMessage: UiMessage? = null,
    val saved: SavedPartition? = null,
    val logOpen: Boolean = false,
    val logLoading: Boolean = false,
    val logText: String? = null,
    val logFailed: Boolean = false,
)

class HomeViewModel(
    private val history: QueryHistoryStore,
    private val device: () -> OtaQueryRequest,
    private val requestUpdate: suspend (OtaQueryRequest) -> OtaLookupOutcome,
    private val resolve: suspend (OtaComponentPacket) -> ResolvedDownloadUrl,
    private val rangeReader: (String) -> HttpRangeReader,
    private val save: suspend (PartitionExtractor, PayloadPartition, String, (Int, Int) -> Unit) -> SavedPartition,
    private val readLog: suspend (String) -> String,
) : ViewModel() {
    private val mutableState = MutableStateFlow(HomeState(device()))
    val state = mutableState.asStateFlow()

    private var packageJob: Job? = null
    private var partitionJob: Job? = null
    private var extractJob: Job? = null
    private var logJob: Job? = null
    private var source: Pair<HttpRangeReader, RemoteZipReader>? = null

    init {
        viewModelScope.launch { history.entries.collect { entries -> mutableState.update { it.copy(history = entries) } } }
    }

    fun editForm(edit: (OtaQueryRequest) -> OtaQueryRequest) {
        mutableState.update { it.copy(form = edit(it.form), queryMessage = null) }
    }

    fun identifyDevice() {
        val detected = device()
        if (detected.otaVersion.isBlank()) {
            mutableState.update { it.copy(queryMessage = UiMessage(R.string.device_not_detected)) }
        } else editForm { it.copy(otaVersion = detected.otaVersion, model = detected.model) }
    }

    fun selectHistory(entry: HistoryEntry) = editForm { entry.toRequest() }

    fun clearHistory() {
        viewModelScope.launch { updateHistory { history.clear() } }
    }

    fun query() {
        val old = state.value
        if (old.querying || old.extracting != null) return
        val normalized = try {
            old.form.normalized()
        } catch (_: IllegalArgumentException) {
            mutableState.update { it.copy(queryMessage = UiMessage(R.string.invalid_request)) }
            return
        }
        cancelPackage()
        logJob?.cancel()
        mutableState.value = HomeState(form = old.form, history = old.history, querying = true)
        viewModelScope.launch {
            val result = requestUpdate(normalized)
            when (result) {
                is OtaLookupOutcome.Found -> {
                    val update = result.update
                    val packets = update.components.sortedWith(
                        compareByDescending<OtaComponentPacket> { it.downloadUrl != null }
                            .thenByDescending { it.type.equals("full", true) || it.type.equals("main", true) }
                            .thenByDescending { it.size ?: 0L },
                    )
                    mutableState.update {
                        it.copy(querying = false, update = update.copy(components = packets),
                            resultVersion = update.otaVersion ?: normalized.otaVersion)
                    }
                    selectPacket(0)
                }
                OtaLookupOutcome.NoUpdate -> setQueryMessage(UiMessage(R.string.no_update))
                is OtaLookupOutcome.Error -> setQueryMessage(errorMessage(result))
            }
            if (result is OtaLookupOutcome.Found || result is OtaLookupOutcome.NoUpdate) {
                updateHistory { history.record(old.form) }
            }
        }
    }

    fun selectPacket(index: Int = state.value.selectedPacket) {
        val old = state.value
        val packet = old.update?.components?.getOrNull(index) ?: return
        if (old.extracting != null) return
        cancelPackage()
        mutableState.update {
            it.copy(selectedPacket = index, resolving = true, resolved = null, resolveFailed = false, metadata = null,
                partitionsOpen = false, manifest = null, loadingPartitions = false, partitionsFailed = false,
                saved = null, extractionMessage = null)
        }
        packageJob = viewModelScope.launch {
            val resolved = ioOrNull { resolve(packet) }
            if (resolved == null) {
                mutableState.update { it.copy(resolving = false, resolveFailed = true) }
                return@launch
            }
            val ranges = rangeReader(resolved.url)
            val zip = RemoteZipReader(ranges)
            source = ranges to zip
            mutableState.update { it.copy(resolving = false, resolved = resolved) }
            if (resolved.expiresAt?.isBefore(java.time.Instant.now()) != true) {
                val metadata = ioOrNull { OtaMetadataReader(zip).read() }
                mutableState.update { it.copy(metadata = metadata) }
            }
        }
    }

    fun showPartitions() {
        val (_, zip) = source ?: return
        mutableState.update { it.copy(partitionsOpen = true) }
        val previous = state.value
        if (previous.loadingPartitions || previous.manifest != null) return
        mutableState.update { it.copy(loadingPartitions = true, partitionsFailed = false) }
        partitionJob = viewModelScope.launch {
            val manifest = ioOrNull { PayloadManifestParser(zip).read() }
            mutableState.update { it.copy(loadingPartitions = false, manifest = manifest, partitionsFailed = manifest == null) }
        }
    }

    fun hidePartitions() = mutableState.update { it.copy(partitionsOpen = false) }

    fun extract(partition: PayloadPartition) {
        val previous = state.value
        if (previous.extracting != null) return
        val (ranges, _) = source ?: return
        val manifest = previous.manifest ?: return
        mutableState.update { it.copy(extracting = ExtractionProgress(partition.name), saved = null, extractionMessage = null) }
        extractJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val saved = save(PartitionExtractor(ranges, manifest), partition, previous.resultVersion) { done, total ->
                    mutableState.update { it.copy(extracting = ExtractionProgress(partition.name, done, total)) }
                }
                mutableState.update { it.copy(saved = saved) }
            } catch (cancelled: CancellationException) {
                mutableState.update { it.copy(extractionMessage = UiMessage(R.string.extraction_cancelled)) }
                throw cancelled
            } catch (error: PartitionExtractionException) {
                val message = when (error.reason) {
                    PartitionExtractionException.Reason.DeltaOperation -> R.string.delta_not_supported
                    PartitionExtractionException.Reason.UnsupportedOperation -> R.string.operation_not_supported
                    PartitionExtractionException.Reason.MissingIntegrity -> R.string.partition_missing_hash
                    PartitionExtractionException.Reason.ChecksumMismatch -> R.string.partition_hash_mismatch
                }
                mutableState.update { it.copy(extractionMessage = UiMessage(message)) }
            } catch (_: IOException) {
                mutableState.update { it.copy(extractionMessage = UiMessage(R.string.extraction_failed)) }
            } catch (_: SecurityException) {
                mutableState.update { it.copy(extractionMessage = UiMessage(R.string.extraction_failed)) }
            } finally {
                mutableState.update { it.copy(extracting = null) }
            }
        }
    }

    fun cancelExtraction() {
        extractJob?.cancel()
    }

    fun showLog() {
        val update = state.value.update ?: return
        val previous = state.value
        mutableState.update { it.copy(logOpen = true, logFailed = false) }
        if (previous.logLoading || previous.logText != null) return
        mutableState.update { it.copy(logLoading = true) }
        logJob = viewModelScope.launch {
            val remote = update.panelUrl?.let { url -> ioOrNull { readLog(url) } }?.takeIf(String::isNotBlank)
            val text = remote ?: update.descriptionText
            mutableState.update { it.copy(logLoading = false, logText = text, logFailed = text.isNullOrBlank()) }
        }
    }

    fun hideLog() = mutableState.update { it.copy(logOpen = false) }

    private fun cancelPackage() {
        packageJob?.cancel()
        partitionJob?.cancel()
        source = null
    }

    private fun setQueryMessage(message: UiMessage) =
        mutableState.update { it.copy(querying = false, queryMessage = message) }

    private fun errorMessage(error: OtaLookupOutcome.Error): UiMessage = when (error.kind) {
        Kind.InvalidRequest -> UiMessage(R.string.invalid_request)
        Kind.Network -> UiMessage(R.string.query_network_error)
        Kind.Protocol -> UiMessage(R.string.query_protocol_error)
        Kind.Server -> UiMessage(R.string.query_server_error,
            listOf(error.code?.toString() ?: "?", error.message.orEmpty()))
    }

    private suspend fun updateHistory(write: suspend () -> Unit) {
        val failed = ioOrNull { write(); false } ?: true
        mutableState.update { it.copy(historyFailed = failed) }
    }

    private suspend fun <T> ioOrNull(block: suspend () -> T): T? = try {
        block().also { currentCoroutineContext().ensureActive() }
    } catch (_: IOException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (_: IllegalArgumentException) {
        currentCoroutineContext().ensureActive()
        null
    }
}
