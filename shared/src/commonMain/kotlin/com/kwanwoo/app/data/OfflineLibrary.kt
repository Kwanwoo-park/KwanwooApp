package com.kwanwoo.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.liftric.kvault.KVault
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Serializable
internal data class SavedReading(val key: String, val title: String, val body: String, val updated: Long)

@Serializable
private data class OfflineData(val owner: Long, val readings: List<SavedReading> = emptyList())

internal class OfflineLibrary(private val vault: KVault) {
    private val key = "offline_readings"
    private var state by mutableStateOf(
        runCatching { vault.string(key)?.let { Json.decodeFromString<OfflineData>(it) } }.getOrNull()
    )
    val owner get() = state?.owner
    val readings get() = state?.readings.orEmpty()

    fun select(id: Long) {
        if (id > 0 && id != owner) persist(OfflineData(id))
    }

    fun put(id: Long, key: String, title: String, body: String) {
        val data = state?.takeIf { it.owner == id } ?: return
        val previous = data.readings.firstOrNull { it.key == key }
        if (previous?.body == body && previous.title == title) return
        val others = data.readings.filterNot { it.key == key }
        val items = if (body.isBlank() && title.isBlank()) others else
            listOf(SavedReading(key, title, body, Clock.System.now().toEpochMilliseconds())) + others
        persist(data.copy(readings = items.take(20)))
    }

    fun remove(key: String) {
        state?.let { persist(it.copy(readings = it.readings.filterNot { item -> item.key == key })) }
    }

    fun clear() {
        state = null
        vault.deleteObject(key)
    }

    private fun persist(value: OfflineData) {
        state = value
        runCatching { vault.set(key, Json.encodeToString(value)) }
    }
}
