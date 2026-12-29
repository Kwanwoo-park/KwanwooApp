@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)
package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.Composable
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.retryDelayMillis
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.io.*
import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

private const val BLOCK = 1_048_576
@Serializable internal data class RoomFile(
    val id: String, val name: String, val kind: String, val size: Long, val offset: Long,
    val ready: Boolean, val expiresAt: Long,
)
@Serializable private data class Upload(val id: String, val name: String, val size: Long)
internal class Transfers(val choose: () -> Unit, val save: (RoomFile) -> Unit)

@Composable internal expect fun rememberTransfers(
    upload: suspend (String, Long, Source) -> Unit,
    download: suspend (RoomFile, Sink) -> Unit,
    failure: (String) -> Unit,
): Transfers

internal suspend fun KwanwooApi.sendRoomFile(
    room: String, name: String, size: Long, input: Source,
    retry: suspend () -> Boolean, progress: (Long) -> Unit,
): Boolean {
    require(roomIdentifier.matches(room) && size in 1..100L*BLOCK)
    val path = "/api/chat/rooms/" + room + "/files"
    val request = Upload(Uuid.random().toString(), name, size)
    suspend fun status(): RoomFile = authorizedPost(path, request).body()
    suspend fun attempt(send: suspend () -> RoomFile): RoomFile? {
        var retries = 0
        while (true) {
            try { return send() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val code = (error as? ApiException)?.statusCode
                if (code != null && code in 400..499 && code !in setOf(408, 409, 429)) throw error
                if (++retries > 3) {
                    if (!retry()) return null
                    retries = 0
                } else delay(error.retryDelayMillis(1000L * retries))
            }
        }
    }
    var item = attempt { status() } ?: return false
    require(item.offset == 0L && item.id == request.id && item.size == size && !item.ready)
    while (!item.ready) {
        val position = item.offset
        val data = withContext(Dispatchers.IO) { input.readByteArray(minOf(size-position, BLOCK.toLong()).toInt()) }
        // Keep this block and the original stream until the server acknowledges its offset.
        var sent = false
        item = attempt {
            if (sent) {
                val saved = status()
                if (saved.offset != position) return@attempt saved
            }
            sent = true
            authorizedRequest(path + "/" + request.id, HttpMethod.Put) {
                parameter("offset", position)
                contentType(ContentType.Application.OctetStream)
                setBody(data)
            }.body<RoomFile>()
        } ?: return false
        require(item.id == request.id && item.size == size && item.offset == position + data.size)
        require(item.ready == (item.offset == size))
        progress(item.offset)
        if (!item.ready) delay(100)
    }
    return true
}

internal suspend fun KwanwooApi.downloadRoomFile(room: String, file: RoomFile, output: Sink, progress: (Long) -> Unit) {
    require(roomIdentifier.matches(room) && roomIdentifier.matches(file.id) && file.size in 1..100L*BLOCK)
    val path = "/api/chat/rooms/" + room + "/files/" + file.id
    var position = 0L
    var retries = 0
    while (position < file.size) {
        val data = try { authorizedGet(path, mapOf("offset" to position.toString())).body<ByteArray>() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            if (++retries > 3) throw error
            delay(1000L * retries)
            continue
        }
        check(data.size.toLong() == minOf(file.size-position, BLOCK.toLong()))
        withContext(Dispatchers.IO) { output.write(data) }
        position += data.size
        progress(position)
        if (position < file.size) delay(100)
    }
    output.flush()
}
