package dev.shallowdusty.oplusotastudio.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.shallowdusty.oplusotastudio.ota.OtaQueryRequest
import dev.shallowdusty.oplusotastudio.ota.OtaRegion
import dev.shallowdusty.oplusotastudio.ota.UpdateMode
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class QueryHistoryStoreTest {
    @TempDir lateinit var directory: File

    @Test fun `normalizes history identity without saving IMEI and can clear records`() = runTest {
        val file = File(directory, "test.preferences_pb")
        val store = QueryHistoryStore(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
        val first = OtaQueryRequest("LE2120_11.H", region = OtaRegion.EU, imei = "867530900001234")
        store.record(first)
        store.record(first.normalized().copy(nvCarrier = "00000000"))
        store.record(first.copy(mode = UpdateMode.Taste))
        val history = store.entries.first()
        assertEquals(listOf(UpdateMode.Taste, UpdateMode.Stable), history.map { it.mode })
        assertEquals("00000000", history.last().toRequest().nvCarrier)
        assertTrue(history.all { it.toRequest().imei.isEmpty() })
        assertFalse(file.readBytes().decodeToString().contains(first.imei))
        store.clear()
        assertTrue(store.entries.first().isEmpty())
    }

    @Test fun `keeps twenty newest unique inputs with latest repeat first`() = runTest {
        val store = QueryHistoryStore(PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(directory, "recent.preferences_pb")
        })
        repeat(24) { store.record(OtaQueryRequest("MODEL_${it}.0")) }
        assertEquals((23 downTo 4).map { "MODEL_$it.0" }, store.entries.first().map { it.otaVersion })
        store.record(OtaQueryRequest("MODEL_4.0"))
        assertEquals("MODEL_4.0", store.entries.first().first().otaVersion)
        assertEquals(20, store.entries.first().size)
    }
}
