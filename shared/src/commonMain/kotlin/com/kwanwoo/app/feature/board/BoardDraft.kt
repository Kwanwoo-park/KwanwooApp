package com.kwanwoo.app.feature.board

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import com.kwanwoo.app.core.storage.DraftPhoto
import com.kwanwoo.app.core.storage.EditorDraftStore
import com.kwanwoo.app.core.storage.EditorText
import com.kwanwoo.app.core.storage.IncomingShare
import com.kwanwoo.app.core.storage.MAX_ATTACHMENTS
import com.kwanwoo.app.core.storage.PhotoAttachment
import com.kwanwoo.app.core.storage.boardDirectory
import com.kwanwoo.app.core.storage.cachePhoto
import com.kwanwoo.app.core.storage.clearBoardDraftFiles
import com.kwanwoo.app.core.storage.collectPhotos
import com.kwanwoo.app.core.storage.editorDraftKey
import com.kwanwoo.app.core.storage.readDraft
import com.kwanwoo.app.core.storage.rememberDraftStore
import com.kwanwoo.app.core.storage.restorePhotos
import kotlin.io.encoding.Base64
import kotlin.uuid.Uuid
import kotlinx.io.Buffer
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class BoardSubmission(val id: String, val text: EditorText, val files: List<String>, val destination: String = "live")

@Serializable
private data class SavedBoardDraft(
    val photos: List<DraftPhoto>, val submission: BoardSubmission? = null, val lastShare: String? = null,
    val sale: SaleTerms? = null,
)

internal const val MAX_ROOF_BASE64 = 8 * 1024 * 1024

internal fun validRoofPhoto(encoded: String) = encoded.length <= MAX_ROOF_BASE64 && encoded.startsWith("/9j/")

internal class BoardDraft(private val store: EditorDraftStore, private val memberId: Long) {
    val directory = store.boardDirectory(memberId)
    private val key = editorDraftKey(memberId, "board-photos")
    private val saved = store.readDraft<SavedBoardDraft>(key)
    private var lastShare = saved?.lastShare
    private var pending = saved?.submission
    private val attachments = mutableStateListOf<PhotoAttachment>().apply {
        addAll(saved?.photos.orEmpty().restorePhotos(directory))
    }
    val photos: List<PhotoAttachment> get() = attachments

    var sale by mutableStateOf(saved?.sale)
        private set

    fun updateSale(terms: SaleTerms?) {
        if (sale == terms) return
        sale = terms
        pending = null
        persist()
    }

    fun add(incoming: List<PhotoAttachment>) {
        val available = MAX_ATTACHMENTS - attachments.size
        attachments.addAll(incoming.take(available))
        incoming.drop(available).forEach(PhotoAttachment::discard)
        persist()
    }

    suspend fun importShare(share: IncomingShare): String? {
        if (lastShare == share.id) return null
        val target = directory ?: return "사진을 보관할 수 없습니다."
        val selection = collectPhotos(share.payload.files, MAX_ATTACHMENTS - photos.size) { file ->
            SystemFileSystem.source(Path(share.folder, file)).buffered().use { cachePhoto(it, target) }
        }
        lastShare = share.id
        add(selection.photos)
        return selection.error ?: share.payload.error
    }

    suspend fun importRoofPhoto(encoded: String): String? {
        val target = directory ?: return "사진을 보관할 수 없습니다."
        val selection = collectPhotos(listOf(encoded), MAX_ATTACHMENTS - photos.size) {
            require(validRoofPhoto(it))
            val input = Buffer().apply { write(Base64.decode(it)) }
            cachePhoto(input, target)
        }
        if (selection.photos.isNotEmpty()) add(selection.photos)
        return selection.error
    }

    fun remove(photo: PhotoAttachment) {
        if (attachments.remove(photo)) {
            persist()
            photo.discard()
        }
    }

    fun submissionId(text: EditorText, destination: String = "live"): String {
        val filenames = photos.map(PhotoAttachment::filename)
        val request = pending?.takeIf { it.text == text && it.files == filenames && it.destination == destination }
            ?: BoardSubmission(Uuid.random().toString(), text, filenames, destination)
        pending = request
        persist()
        return request.id
    }

    fun clear() {
        sale = null
        store.write(key, null)
        pending = null
        attachments.forEach(PhotoAttachment::discard)
        attachments.clear()
        store.clearBoardDraftFiles(memberId)
    }

    private fun persist() {
        if (directory == null) return
        val savedPhotos = photos.map(::DraftPhoto)
        val record = SavedBoardDraft(savedPhotos, pending, lastShare, sale)
        store.write(key, if (savedPhotos.isEmpty() && sale == null) null else Json.encodeToString(record))
    }
}

@Composable
internal fun rememberBoardDraft(memberId: Long): BoardDraft {
    val store = rememberDraftStore()
    return remember(store, memberId) { BoardDraft(store, memberId) }
}
