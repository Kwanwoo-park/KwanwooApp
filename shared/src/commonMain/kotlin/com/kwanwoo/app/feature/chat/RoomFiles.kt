@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)
package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.Composable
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
    room: String, name: String, size: Long, input: Source, progress: (Long) -> Unit,
) {
    require(roomIdentifier.matches(room) && size in 1..100L*BLOCK)
    val path = "/api/chat/rooms/" + room + "/files"
    val request = Upload(Uuid.random().toString(), name, size)
    suspend fun status(): RoomFile = authorizedPost(path, request).body()
    var item = status()
    require(item.offset == 0L && item.id == request.id)
    while (!item.ready) {
        val position = item.offset
        val data = withContext(Dispatchers.IO) { input.readByteArray(minOf(size-position, BLOCK.toLong()).toInt()) }
        var retries = 0
        while (true) {
            try {
                item = authorizedRequest(path + "/" + request.id, HttpMethod.Put) {
                    parameter("offset", position)
                    contentType(ContentType.Application.OctetStream)
                    setBody(data)
                }.body()
                break
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (++retries > 3) throw error
                delay(1000L * retries)
                item = status()
                if (item.offset != position) break
            }
        }
        require(item.id == request.id && item.offset == position + data.size && item.offset <= size)
        progress(item.offset)
        if (!item.ready) delay(100)
    }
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
