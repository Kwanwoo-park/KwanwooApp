package com.kwanwoo.app.feature.journal

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.storage.PhotoAttachment
import com.kwanwoo.app.core.storage.uploadPhotos
import com.kwanwoo.app.data.BoardVisibility
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.ResultResponse
import com.kwanwoo.app.data.nextPageIndex
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@Serializable
internal data class DiaryImage(val imageUrl: String)

@Serializable
internal data class RemoteDiary(
    val id: Long,
    val title: String,
    val content: String = "",
    val registerTime: String = "",
    val images: List<DiaryImage> = emptyList(),
)

@Serializable
internal data class DiaryPage(
    val diaries: List<RemoteDiary>,
    val hasNext: Boolean,
    val nextPage: Int,
    val totalCount: Long? = null,
)

@Serializable
private data class DiaryDetail(val diary: RemoteDiary)

@Serializable
internal data class DiaryDraft(
    val id: Long?,
    val title: String,
    val content: String,
    val images: List<DiaryImage>,
) {
    // Older servers default to PUBLIC when the field is omitted.
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    private val visibility = BoardVisibility.PRIVATE
}

@Serializable
private data class DiaryUpload(val imageUrls: List<String>)

internal suspend fun KwanwooApi.loadDiaries(query: String, page: Int): DiaryPage =
    authorizedRequest(if (query.isBlank()) "/api/diary/list" else "/api/diary/search") {
        if (query.isNotBlank()) parameter("title", query)
        parameter("page", page)
    }.body()

internal suspend fun KwanwooApi.loadDiary(id: Long): RemoteDiary =
    authorizedGet("/api/diary/$id").body<DiaryDetail>().diary

internal suspend fun KwanwooApi.saveDiary(draft: DiaryDraft): RemoteDiary =
    authorizedRequest(
        if (draft.id == null) "/api/diary/write" else "/api/diary/update",
        if (draft.id == null) HttpMethod.Post else HttpMethod.Patch,
    ) { setBody(draft) }.body<DiaryDetail>().diary

internal suspend fun KwanwooApi.deleteDiary(id: Long) {
    authorizedRequest("/api/diary/$id", HttpMethod.Delete)
}

internal suspend fun KwanwooApi.uploadDiaryPhotos(photos: List<PhotoAttachment>): List<DiaryImage> =
    uploadPhotos("/api/diary/image/upload", photos).body<DiaryUpload>().imageUrls.map(::DiaryImage)

@Serializable
internal data class RemoteCollection(val id: Long, val description: String = "", val imgSrc: String? = null, val url: String? = null)

@Serializable
internal data class CollectionPage(
    val collection: List<RemoteCollection> = emptyList(),
    val nextCursor: Int = 0,
    val result: Long,
    val message: String? = null,
) {
    fun nextPage(currentPage: Int): Int? =
        nextPageIndex(currentPage, nextCursor)?.takeIf { collection.size >= COLLECTION_PAGE_SIZE }
}

internal const val COLLECTION_PAGE_SIZE = 30

@Serializable
internal data class CollectionDraft(val description: String, val imgSrc: String, val url: String)

@Serializable
private data class CollectionUpload(val imgSrc: String)

internal suspend fun KwanwooApi.loadCollection(page: Int, query: String = ""): CollectionPage {
    val response = authorizedRequest("/api/collection/load") {
        parameter("cursor", page)
        parameter("limit", COLLECTION_PAGE_SIZE)
        if (query.isNotBlank()) parameter("query", query)
    }
    val data = response.body<CollectionPage>()
    if (data.result <= 0) throw ApiException(data.message ?: "소장본을 불러오지 못했습니다", response.status.value)
    return data
}

internal suspend fun KwanwooApi.saveCollection(draft: CollectionDraft) {
    authorizedPost("/api/collection/save/collection", draft)
}

internal suspend fun KwanwooApi.uploadCollectionPhoto(photo: PhotoAttachment): String =
    uploadPhotos("/api/collection/save/img", listOf(photo)).body<CollectionUpload>().imgSrc

internal suspend fun KwanwooApi.deleteCollections(ids: List<Long>) {
    val response = authorizedRequest("/api/collection/delete", HttpMethod.Delete) { setBody(ids) }
    val result = response.body<ResultResponse>()
    if (result.result <= 0) throw ApiException(result.message ?: "소장본을 삭제하지 못했습니다", response.status.value)
}

@Serializable
internal data class RemoteBookReview(
    val id: Long,
    val reviewTitle: String,
    val bookTitle: String,
    val bookAuthor: String,
    val rating: Int,
    val finishedDate: String? = null,
    val content: String = "",
    val excerpt: String = "",
    val writerName: String = "",
    val registerTime: String = "",
)

@Serializable
internal data class BookReviewDraft(
    val reviewTitle: String,
    val bookTitle: String,
    val bookAuthor: String,
    val rating: Int,
    val finishedDate: String?,
    val content: String,
)

@Serializable
internal data class BookReviewPage(val reviews: List<RemoteBookReview>, val page: Int, val hasNext: Boolean)

@Serializable
private data class BookReviewDetail(val review: RemoteBookReview)

internal suspend fun KwanwooApi.loadBookReviews(keyword: String, page: Int): BookReviewPage =
    authorizedRequest("/api/book-reviews") {
        parameter("keyword", keyword)
        parameter("page", page)
    }.body()

internal suspend fun KwanwooApi.loadBookReview(id: Long): RemoteBookReview =
    authorizedGet("/api/book-reviews/$id").body<BookReviewDetail>().review

internal suspend fun KwanwooApi.saveBookReview(id: Long?, draft: BookReviewDraft): RemoteBookReview =
    authorizedRequest(
        if (id == null) "/api/book-reviews" else "/api/book-reviews/$id",
        if (id == null) HttpMethod.Post else HttpMethod.Patch,
    ) { setBody(draft) }.body<BookReviewDetail>().review

internal suspend fun KwanwooApi.deleteBookReview(id: Long) {
    authorizedRequest("/api/book-reviews/$id", HttpMethod.Delete)
}
