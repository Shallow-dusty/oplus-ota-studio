package dev.shallowdusty.oplusotastudio.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.shallowdusty.oplusotastudio.ota.OtaQueryRequest
import dev.shallowdusty.oplusotastudio.ota.OtaRegion
import dev.shallowdusty.oplusotastudio.ota.UpdateMode
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal val Context.otaHistoryDataStore by preferencesDataStore("query_history")

@Serializable
data class HistoryEntry(
    val otaVersion: String,
    val model: String,
    val region: OtaRegion,
    val nvCarrier: String,
    val mode: UpdateMode,
) {
    fun toRequest() = OtaQueryRequest(otaVersion, model, region, nvCarrier, mode)

    companion object {
        fun from(input: OtaQueryRequest) = HistoryEntry(
            input.otaVersion.trim(), input.model.trim(), input.region, input.nvCarrier.trim(), input.mode,
        )
    }
}

class QueryHistoryStore(private val store: DataStore<Preferences>) {
    val entries = store.data.catch { failure ->
        if (failure is IOException) emit(emptyPreferences()) else throw failure
    }.map { decode(it[KEY]) }

    suspend fun record(input: OtaQueryRequest) {
        val entry = HistoryEntry.from(input)
        val key = entry.identity()
        store.edit { prefs ->
            val previous = decode(prefs[KEY]).filterNot { it.identity() == key }
            prefs[KEY] = Json.encodeToString((listOf(entry) + previous).take(LIMIT))
        }
    }

    suspend fun clear() {
        store.edit { it.remove(KEY) }
    }

    // The latest carrier replaces the prior value for the same device, region, and channel.
    private fun HistoryEntry.identity() = toRequest().normalized().copy(nvCarrier = "")

    private fun decode(raw: String?): List<HistoryEntry> = try {
        raw?.let { Json.decodeFromString<List<HistoryEntry>>(it) }.orEmpty()
            .filter { it.otaVersion.isNotBlank() }.take(LIMIT)
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    private companion object {
        val KEY = stringPreferencesKey("queries")
        const val LIMIT = 20
    }
}
