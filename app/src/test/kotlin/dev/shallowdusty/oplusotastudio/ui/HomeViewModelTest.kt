package dev.shallowdusty.oplusotastudio.ui

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import dev.shallowdusty.oplusotastudio.R
import dev.shallowdusty.oplusotastudio.data.HistoryEntry
import dev.shallowdusty.oplusotastudio.data.QueryHistoryStore
import dev.shallowdusty.oplusotastudio.ota.*
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    @TempDir lateinit var directory: File

    @BeforeEach fun setUpMain() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @AfterEach fun tearDownMain() {
        Dispatchers.resetMain()
    }

    @Test fun `derived fields go into requests and duplicate taps are ignored`() = runTest {
        val finish = CompletableDeferred<OtaLookupOutcome>()
        val inputs = mutableListOf<OtaQueryRequest>()
        withViewModel({ input -> inputs += input; finish.await() }) { vm ->
            vm.identifyDevice()
            assertEquals("DETECTED_11.H", vm.state.value.form.otaVersion)
            vm.selectHistory(HistoryEntry("LE2120_11.H", "", OtaRegion.EU, "", UpdateMode.Taste))
            vm.query()
            assertTrue(vm.state.value.querying)
            vm.query()
            runCurrent()
            assertEquals(1, inputs.size)
            val sent = inputs.single()
            assertEquals("LE2120_11.H.01_0001_197001010000", sent.otaVersion)
            assertEquals("LE2120EEA", sent.model)
            assertEquals("01000100", sent.nvCarrier)
            assertEquals(UpdateMode.Taste, sent.mode)
            finish.complete(OtaLookupOutcome.NoUpdate)
            advanceUntilIdle()
            assertFalse(vm.state.value.querying)
            assertEquals(R.string.no_update, vm.state.value.queryMessage?.res)
        }
    }

    @Test fun `missing input and server errors produce localized UI state`() = runTest {
        var queries = 0
        withViewModel({
            queries++
            OtaLookupOutcome.Error(OtaLookupOutcome.Error.Kind.Server, 403, "denied")
        }) { vm ->
            vm.editForm { it.copy(otaVersion = "") }
            vm.query()
            assertEquals(R.string.invalid_request, vm.state.value.queryMessage?.res)
            assertEquals(0, queries)
            vm.editForm { it.copy(otaVersion = "PJZ110_15.0") }
            vm.query()
            advanceUntilIdle()
            assertEquals(1, queries)
            assertFalse(vm.state.value.querying)
            assertEquals(UiMessage(R.string.query_server_error, listOf("403", "denied")), vm.state.value.queryMessage)
            assertTrue(vm.state.value.history.isEmpty())
        }
    }

    @Test fun `full packet leads the result and resolver failure remains retryable`() = runTest {
        val full = OtaComponentPacket(type = "full", url = "https://example.com/full.zip", size = 6_000_000_000)
        val other = OtaComponentPacket(url = "https://example.com/other.zip", size = 9_000_000_000)
        withViewModel({ OtaLookupOutcome.Found(OtaUpdateResponse(components = listOf(other, full))) }) { vm ->
            vm.query()
            advanceUntilIdle()
            val state = vm.state.value
            assertFalse(state.querying)
            assertEquals(full, state.update?.components?.first())
            assertEquals("DETECTED_11.H.01_0001_197001010000", state.resultVersion)
            assertEquals(0, state.selectedPacket)
            assertTrue(state.resolveFailed)
            vm.selectPacket(1)
            advanceUntilIdle()
            assertEquals(1, vm.state.value.selectedPacket)
        }
    }

    private suspend fun TestScope.withViewModel(
        query: suspend (OtaQueryRequest) -> OtaLookupOutcome,
        inspect: suspend (HomeViewModel) -> Unit,
    ) {
        val history = QueryHistoryStore(PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(directory, "view-model.preferences_pb")
        })
        val vm = HomeViewModel(history, { OtaQueryRequest("DETECTED_11.H") }, query,
            { throw java.io.IOException("network") }, { error("Unexpected Range request") },
            { _, _, _, _ -> error("Unexpected save") }, { error("Unexpected log request") })
        try {
            inspect(vm)
        } finally {
            vm.viewModelScope.cancel()
            runCurrent()
        }
    }
}
