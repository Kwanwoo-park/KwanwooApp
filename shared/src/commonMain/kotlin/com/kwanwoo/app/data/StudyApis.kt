package com.kwanwoo.app.data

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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

@Serializable
internal enum class TodoFrequency(val label: String) { DAILY("매일"), WEEKLY("매주") }

internal enum class TodoDueFilter { OVERDUE, TODAY, UPCOMING }

@Serializable
internal data class RemoteTodo(
    val id: Long,
    val content: String,
    val completed: Boolean,
    val dueDate: String? = null,
    val completedAt: String? = null,
    val sourceUrl: String? = null,
    val seriesId: Long? = null,
    val frequency: TodoFrequency? = null,
    val repeatActive: Boolean = false,
)

@Serializable
internal data class TodoPage(val list: List<RemoteTodo>, val hasNext: Boolean)

@Serializable
private data class TodoRequest(
    val content: String, val dueDate: String? = null,
    val boardId: Long? = null, val roomId: String? = null, val messageId: String? = null,
    val frequency: TodoFrequency? = null,
)

internal data class TodoSource(val boardId: Long? = null, val roomId: String? = null, val messageId: String? = null)

@Serializable
private data class TodoCompletionRequest(val completed: Boolean)

internal suspend fun KwanwooApi.loadTodos(completed: Boolean?, due: TodoDueFilter?, page: Int): TodoPage =
    authorizedRequest("/api/todo") {
        parameter("page", page)
        completed?.let { parameter("completed", it) }
        due?.let { parameter("due", it.name) }
    }.body()

internal suspend fun KwanwooApi.createTodo(content: String, dueDate: String?, source: TodoSource? = null, frequency: TodoFrequency? = null) {
    val path = if (frequency == null) "/api/todo" else "/api/todo/series"
    if (frequency != null) {
        if (dueDate == null) throw ApiException("반복할 첫 마감일을 선택해주세요")
        if (!supports(MobileFeature.RECURRING_TODOS)) throw ApiException("서버가 반복 할 일을 지원하지 않습니다")
    }
    authorizedPost(path, TodoRequest(content.trim(), dueDate, source?.boardId, source?.roomId, source?.messageId, frequency))
    todoChanged()
}

internal suspend fun KwanwooApi.stopTodoSeries(id: Long) {
    authorizedRequest("/api/todo/series/$id", HttpMethod.Delete)
    todoChanged()
}

internal suspend fun KwanwooApi.updateTodo(id: Long, content: String) {
    authorizedRequest("/api/todo/$id", HttpMethod.Patch) { setBody(TodoRequest(content.trim())) }
    todoChanged()
}

internal suspend fun KwanwooApi.updateTodoDueDate(id: Long, dueDate: String?) {
    authorizedRequest("/api/todo/$id/due-date", HttpMethod.Patch) {
        setBody(buildJsonObject { put("dueDate", dueDate?.let(::JsonPrimitive) ?: JsonNull) })
    }
    todoChanged()
}

internal suspend fun KwanwooApi.setTodoDone(id: Long, completed: Boolean) {
    authorizedRequest("/api/todo/$id/completion", HttpMethod.Patch) { setBody(TodoCompletionRequest(completed)) }
    todoChanged()
}

internal suspend fun KwanwooApi.deleteTodo(id: Long) {
    authorizedRequest("/api/todo/$id", HttpMethod.Delete)
    todoChanged()
}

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

internal enum class NotificationPeriod { DAY, WEEK, MONTH, ALL }

internal enum class NotificationGroup { FAVORITE, CHAT, COMMENT, FOLLOW, REPLY, ADMIN, TRAN, CALL }

internal fun RemoteNotification.isTodoReminder(): Boolean =
    notiGroup == "ADMIN" && url?.let(::secureStudyUrl)?.encodedPath == "/todo"

@Serializable
internal data class NotificationHistoryPage(
    val list: List<RemoteNotification>,
    val hasMore: Boolean,
    val asOf: String,
    val nextBeforeTime: String? = null,
    val nextBeforeId: Long? = null,
    val unreadCounts: List<NotificationGroupCount> = emptyList(),
)

@Serializable
internal data class NotificationGroupCount(val group: String, val count: Long)

@Serializable
internal data class NotificationReadEvent(
    val notificationId: Long? = null,
    val notiGroup: String? = null,
    val url: String? = null,
    val readBefore: String,
) {
    fun covers(notification: RemoteNotification): Boolean {
        if (notificationId != null && notificationId != notification.id) return false
        if (notiGroup != null && (notiGroup != notification.notiGroup || url != notification.url)) return false
        val revision = notification.updateTime ?: notification.registerTime
        if (revision.isBlank()) return true
        val watermark = serverLocalTime(readBefore) ?: return false
        return serverLocalTime(revision)?.let { it <= watermark } == true
    }
}

@Serializable
private data class UnreadNotificationCount(val count: Long)

internal suspend fun KwanwooApi.loadNotifications(
    period: NotificationPeriod,
    group: NotificationGroup?,
    previousPage: NotificationHistoryPage?,
): NotificationHistoryPage = authorizedRequest("/api/notification/history") {
    parameter("period", period.name)
    group?.let { parameter("group", it.name) }
    previousPage?.let {
        parameter("asOf", it.asOf)
        parameter("beforeTime", it.nextBeforeTime)
        parameter("beforeId", it.nextBeforeId)
    }
}.body()

internal suspend fun KwanwooApi.countUnread(): Long =
    authorizedGet("/api/notification/count/unread").body<UnreadNotificationCount>().count

internal suspend fun KwanwooApi.markAllRead() {
    authorizedRequest("/api/notification/mark-all-as-read", HttpMethod.Patch)
}

internal suspend fun KwanwooApi.markNotificationRead(id: Long) {
    authorizedRequest("/api/notification/mark-as-read", HttpMethod.Patch) { parameter("id", id) }
}

internal suspend fun KwanwooApi.deleteNotification(id: Long) {
    authorizedRequest("/api/notification/$id", HttpMethod.Delete)
}

@Serializable
internal data class RemoteTransaction(
    val id: Long,
    val transactionType: String,
    val transactionStatus: String,
    val amount: Long,
    val fee: Long = 0,
    val withdrawalAccount: String? = null,
    val depositAccount: String? = null,
    val memo: String? = null,
    val counterpartyName: String? = null,
    val transactionTime: String = "",
    val cancelable: Boolean = false,
)

@Serializable
internal data class TransactionPage(
    val list: List<RemoteTransaction>, val page: Int, val totalPages: Int, val hasNext: Boolean, val hasPrevious: Boolean,
)

internal suspend fun KwanwooApi.loadTransactions(account: String, page: Int): TransactionPage =
    authorizedRequest("/api/account/transactions") {
        parameter("account", account)
        parameter("page", page)
    }.body()

internal fun Long.groupedDigits(): String {
    val text = toString()
    val digits = text.removePrefix("-").reversed().chunked(3).joinToString(",").reversed()
    return if (text.startsWith('-')) "-$digits" else digits
}
