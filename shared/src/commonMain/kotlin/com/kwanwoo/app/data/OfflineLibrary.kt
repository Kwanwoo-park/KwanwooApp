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
internal data class PendingText(
    val id: String, val roomId: String, val message: String, val replyToId: String? = null,
)

@Serializable
private data class OfflineData(
    val owner: Long, val readings: List<SavedReading> = emptyList(), val cursor: Long? = null,
    val pending: List<PendingText> = emptyList(),
)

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

    val outbox get() = state?.pending.orEmpty()

    fun enqueue(row: PendingText): Boolean {
        val data = state ?: return false
        if (data.pending.size >= 50 || row.message.isBlank() || row.message.length > 255) return false
        if (data.pending.none { it.id == row.id }) persist(data.copy(pending = data.pending + row))
        return true
    }

    fun discard(id: String) {
        state?.let { data -> persist(data.copy(pending = data.pending.filterNot { it.id == id })) }
    }

    fun cursor(owner: Long): Long? = state?.takeIf { it.owner == owner }?.cursor

    fun advance(owner: Long, cursor: Long, invalidated: Set<String>, reset: Boolean) {
        val data = state?.takeIf { it.owner == owner } ?: return
        if (cursor == data.cursor && !reset && invalidated.isEmpty()) return
        persist(data.copy(cursor = cursor, readings = data.readings.filterNot {
            it.key in invalidated || (reset && it.key.startsWith("chat:"))
        }))
    }

    fun remove(key: String) {
        state?.let { data ->
            persist(data.copy(readings = data.readings.filterNot { it.key == key },
                pending = data.pending.filterNot { "chat:" + it.roomId == key }))
        }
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
