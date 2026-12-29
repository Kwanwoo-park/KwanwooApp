package com.kwanwoo.app.feature.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.SecureVault
import kotlin.uuid.Uuid
import kotlinx.serialization.json.Json

@Composable
internal expect fun rememberMoveVault(): SecureVault

@Composable
internal fun rememberMoves(owner: Long): PendingMoves {
    val vault = rememberMoveVault()
    return remember(owner, vault) {
        val key = "moves.$owner"
        PendingMoves({ vault.string(key) }) { value -> vault.set(key, value) }
    }
}

// Account details stay inside the encrypted value, never in a preference key.
internal class PendingMoves(private val load: () -> String?, private val save: (String) -> Boolean) {
    private fun read() = load()?.let { Json.decodeFromString<Map<String, String>>(it) }.orEmpty()

    // Only read the encrypted vault once while the user is typing.
    private var known = runCatching { read().keys }.getOrNull()

    private fun persist(entries: Map<String, String>) {
        check(save(Json.encodeToString(entries))) { "거래 요청 번호를 저장하지 못했습니다" }
        known = entries.keys
    }

    fun pending(source: String, amount: Long, target: String?): Boolean =
        known?.contains("$source:$amount:${target.orEmpty()}") == true

    @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
    suspend fun <T> submit(
        source: String, amount: Long, target: String?, receiptOnly: Boolean = false, send: suspend (String) -> T,
    ): T {
        val request = "$source:$amount:${target.orEmpty()}"
        val entries = read()
        if (receiptOnly && request !in entries) {
            throw ApiException("일치하는 미확인 이체가 없습니다. 거래 내역을 확인해 주세요.", 409)
        }
        val id = entries[request] ?: Uuid.random().toString().also {
            persist(entries + (request to it))
        }
        // A lost response or cancellation leaves the key available to the next confirmation.
        val result = send(id)
        val remaining = read()
        if (remaining[request] == id) persist(remaining - request)
        return result
    }
}
