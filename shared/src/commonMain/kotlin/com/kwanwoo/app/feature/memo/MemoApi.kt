package com.kwanwoo.app.feature.memo

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.cookie
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.parseServerSetCookieHeader
import kotlinx.serialization.Serializable

@Serializable
internal enum class MemoColor { LAVENDER, MINT, AMBER, ROSE }

@Serializable
internal data class RemoteMemoSummary(
    val id: Long,
    val title: String,
    val preview: String,
    val color: MemoColor,
    val pinned: Boolean,
)

@Serializable
internal data class MemoPage(
    val content: List<RemoteMemoSummary>,
    val page: Int,
    val totalPages: Int,
    val matchedCount: Long? = null,
    val totalCount: Long? = null,
    val pinnedCount: Long? = null,
)

@Serializable
internal data class RemoteMemo(
    val id: Long,
    val title: String,
    val content: String,
    val color: MemoColor,
    val pinned: Boolean,
    val version: Long,
    val pending: Boolean = false,
    val conflicted: Boolean = false,
)

@Serializable
internal data class MemoRequest(
    val title: String,
    val content: String,
    val color: MemoColor,
    val pinned: Boolean,
    val version: Long?,
    val creationKey: String? = null,
    val operationKey: String,
)

@Serializable
private data class MemoContentsRequest(
    val title: String,
    val content: String,
    val version: Long,
    val operationKey: String,
)

@Serializable
private data class MemoSettingsRequest(val color: MemoColor, val pinned: Boolean, val version: Long, val operationKey: String)

@Serializable
internal data class MemoStatus(val version: Long, val pending: Boolean, val conflicted: Boolean)

@Serializable
private data class MemoCsrf(val headerName: String, val token: String)

internal suspend fun KwanwooApi.loadMemos(query: String, pinnedOnly: Boolean, color: MemoColor?, page: Int): MemoPage =
    authorizedRequest("/api/memos") {
        parameter("query", query)
        parameter("pinnedOnly", pinnedOnly)
        color?.let { parameter("color", it.name) }
        parameter("page", page)
    }.body()

internal suspend fun KwanwooApi.loadMemo(id: Long): RemoteMemo = authorizedGet("/api/memos/$id").body()

internal suspend fun KwanwooApi.loadMemoStatus(id: Long): MemoStatus = authorizedGet("/api/memos/$id/status").body()

internal suspend fun KwanwooApi.createMemo(request: MemoRequest, draft: Boolean): RemoteMemo =
    writeMemo("/api/memos", HttpMethod.Post) {
        parameter("draft", draft)
        setBody(request)
    }.body()

internal suspend fun KwanwooApi.updateMemo(id: Long, request: MemoRequest): RemoteMemo =
    writeMemo("/api/memos/$id", HttpMethod.Put) { setBody(request) }.body()

internal suspend fun KwanwooApi.saveMemoDraft(id: Long, request: MemoRequest): MemoStatus =
    writeMemo("/api/memos/$id/draft", HttpMethod.Patch) {
        setBody(MemoContentsRequest(request.title, request.content, requireNotNull(request.version), request.operationKey))
    }.body()

internal suspend fun KwanwooApi.saveMemoSettings(id: Long, request: MemoRequest): RemoteMemo =
    writeMemo("/api/memos/$id/settings", HttpMethod.Patch) {
        setBody(MemoSettingsRequest(request.color, request.pinned, requireNotNull(request.version), request.operationKey))
    }.body()

internal suspend fun KwanwooApi.reloadMemo(id: Long, version: Long): RemoteMemo =
    writeMemo("/api/memos/$id/reload", HttpMethod.Post) { parameter("version", version) }.body()

internal suspend fun KwanwooApi.deleteMemo(id: Long, version: Long) {
    writeMemo("/api/memos/$id", HttpMethod.Delete) { parameter("version", version) }
    offline?.remove("memo:" + id)
}

private const val MEMO_CSRF_COOKIE = "MEMOS-CSRF"

private suspend fun KwanwooApi.writeMemo(
    path: String,
    method: HttpMethod,
    configure: HttpRequestBuilder.() -> Unit,
): HttpResponse {
    suspend fun writeWithCsrf(): HttpResponse {
        val response = authorizedGet("/api/memos/csrf")
        val csrf = response.body<MemoCsrf>()
        val csrfCookie = response.headers.getAll(HttpHeaders.SetCookie).orEmpty()
            .firstOrNull { it.substringBefore('=').trim() == MEMO_CSRF_COOKIE }
            ?.let(::parseServerSetCookieHeader)
        if (csrfCookie == null || !csrf.headerName.equals("X-XSRF-TOKEN", ignoreCase = true)) {
            throw ApiException("메모 저장에 필요한 인증 정보를 받지 못했습니다")
        }

        return authorizedRequest(path, method) {
            cookie(MEMO_CSRF_COOKIE, csrfCookie.value)
            header(csrf.headerName, csrf.token)
            configure()
        }
    }

    return try {
        writeWithCsrf()
    } catch (exception: ApiException) {
        if (exception.code != "CSRF_INVALID") throw exception
        writeWithCsrf()
    }
}

@Serializable
internal data class MemoSnapshot(val title: String, val content: String, val savedAt: String? = null)

@Serializable
internal data class MemoHistory(val current: RemoteMemo, val history: List<MemoSnapshot>)

internal suspend fun KwanwooApi.memoHistory(id: Long): MemoHistory {
    if (!supports(MobileFeature.MEMO_HISTORY)) throw ApiException("현재 서버는 변경 기록을 지원하지 않습니다.", 404)
    // A 404 may refer to a deleted memo. Other memos can still have history.
    return authorizedGet("/api/memos/$id/history").body()
}
