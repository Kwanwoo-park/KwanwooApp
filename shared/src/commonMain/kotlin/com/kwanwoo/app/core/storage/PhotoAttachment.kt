package com.kwanwoo.app.core.storage

import androidx.compose.runtime.Composable
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.feature.board.BoardSale
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.ResultResponse
import io.ktor.client.call.body
import io.ktor.client.request.forms.InputProvider
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable

internal const val MAX_ATTACHMENTS = 10
internal const val MAX_ATTACHMENT_BYTES = 20L * 1024 * 1024

internal data class PhotoAttachment(val path: Path, val filename: String, val mediaType: String, val length: Long) {
    fun source(): Source = SystemFileSystem.source(path).buffered()
    fun discard() { runCatching { SystemFileSystem.delete(path, mustExist = false) } }
}

internal data class PhotoSelection(val photos: List<PhotoAttachment>, val error: String?)

@Composable
internal expect fun rememberPhotoPicker(remaining: Int, directory: Path? = null, onSelection: (PhotoSelection) -> Unit): () -> Unit

internal suspend fun <T> collectPhotos(items: List<T>, remaining: Int, importPhoto: (T) -> PhotoAttachment): PhotoSelection {
    val photos = mutableListOf<PhotoAttachment>()
    val allowed = remaining.coerceIn(0, MAX_ATTACHMENTS)
    var error: String? = null
    try {
        withContext(Dispatchers.Default) {
            for (item in items.take(allowed)) {
                ensureActive()
                try {
                    photos += importPhoto(item)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    if (error == null) error = (exception as? ApiException)?.message ?: "사진 파일을 열지 못했습니다"
                }
            }
        }
    } catch (exception: CancellationException) {
        photos.forEach(PhotoAttachment::discard)
        throw exception
    }
    if (items.size > allowed && error == null) error = "사진은 최대 ${MAX_ATTACHMENTS}장까지 첨부할 수 있습니다"
    return PhotoSelection(photos, error)
}

private enum class PhotoFormat(val extension: String, val mediaType: String) {
    JPEG("jpg", "image/jpeg"), PNG("png", "image/png"), GIF("gif", "image/gif"),
}

@OptIn(ExperimentalUuidApi::class)
internal fun cachePhoto(input: Source, cacheDirectory: Path): PhotoAttachment {
    if (!input.request(8)) throw ApiException("사진 파일이 비어 있거나 형식이 올바르지 않습니다")
    val header = input.peek().readByteArray(8)
    val format = when {
        header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte() -> PhotoFormat.JPEG
        header.contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) -> PhotoFormat.PNG
        header.copyOf(6).decodeToString() in setOf("GIF87a", "GIF89a") -> PhotoFormat.GIF
        else -> throw ApiException("JPEG, PNG, GIF 사진을 첨부할 수 있습니다")
    }
    val filename = "photo-${Uuid.random()}.${format.extension}"
    val path = Path(cacheDirectory, filename)
    var length = 0L
    try {
        SystemFileSystem.createDirectories(cacheDirectory)
        SystemFileSystem.sink(path).buffered().use { output ->
            val buffer = ByteArray(16_384)
            while (true) {
                val count = input.readAtMostTo(buffer)
                if (count == -1) break
                length += count
                if (length > MAX_ATTACHMENT_BYTES) throw ApiException("사진 한 장은 최대 20MB까지 첨부할 수 있습니다")
                output.write(buffer, endIndex = count)
            }
        }
        return PhotoAttachment(path, filename, format.mediaType, length)
    } catch (exception: Exception) {
        runCatching { SystemFileSystem.delete(path, mustExist = false) }
        throw exception
    }
}

internal suspend fun KwanwooApi.writePost(
    content: String, visibility: BoardVisibility, photos: List<PhotoAttachment>, publishId: String? = null,
    draft: Boolean = false, at: String? = null, sale: BoardSale? = null,
): Long {
    if (photos.isEmpty()) throw ApiException("사진을 한 장 이상 첨부해 주세요")
    val text = content.trim()
    if (text.isEmpty()) throw ApiException("게시글 내용을 입력해 주세요")
    val fields = buildMap {
        put("content", text)
        put("visibility", visibility.name)
        if (sale != null) putAll(sale.fields())
        if (publishId != null) put("publishId", publishId)
        if (draft) put("draft","true")
        if (at != null) put("publishAt",at)
    }
    val result = uploadPhotos("/api/board/write", photos, fields = fields).body<ResultResponse>()
    if (result.result <= 0) throw ApiException(result.message ?: "게시글을 작성하지 못했습니다")
    return result.result
}

@Serializable
private data class ChatPhotoUpload(val messageId: String)

internal suspend fun KwanwooApi.uploadChatPhotos(roomId: String, photos: List<PhotoAttachment>): String =
    uploadPhotos("/api/chat/sendImage", photos, "roomId" to roomId).body<ChatPhotoUpload>().messageId

internal suspend fun KwanwooApi.uploadPhotos(
    path: String,
    photos: List<PhotoAttachment>,
    query: Pair<String, String>? = null,
    method: HttpMethod = HttpMethod.Post,
    fields: Map<String, String> = emptyMap(),
): HttpResponse {
    require(photos.size in 1..MAX_ATTACHMENTS)
    val multipart = MultiPartFormDataContent(formData {
        fields.forEach { (name, value) ->
            append(name, value, Headers.build { append(HttpHeaders.ContentType, "text/plain; charset=UTF-8") })
        }
        photos.forEach { photo ->
            append("file", InputProvider(photo.length, photo::source), Headers.build {
                append(HttpHeaders.ContentType, photo.mediaType)
                append(HttpHeaders.ContentDisposition, "filename=\"${photo.filename}\"")
            })
        }
    })
    return authorizedRequest(path, method) {
        query?.let { (name, value) -> parameter(name, value) }
        contentType(multipart.contentType)
        setBody(multipart)
    }
}
