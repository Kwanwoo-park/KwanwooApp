package com.kwanwoo.app.feature.todo

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.todoChanged
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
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
    val startDate: String? = null,
)

internal fun todoPeriod(start: String?, end: String?): String? =
    if (start != null && end != null) "$start ~ $end" else null

internal val RemoteTodo.dateLabel: String?
    get() = todoPeriod(startDate, dueDate) ?: dueDate?.let { "마감 $it" }

@Serializable
internal data class TodoPage(val list: List<RemoteTodo>, val hasNext: Boolean)

@Serializable
private data class TodoRequest(
    val content: String, val dueDate: String? = null,
    val boardId: Long? = null, val roomId: String? = null, val messageId: String? = null,
    val frequency: TodoFrequency? = null,
    val startDate: String? = null,
)

internal data class TodoSource(val boardId: Long? = null, val roomId: String? = null, val messageId: String? = null)

@Serializable
private data class TodoCompletionRequest(val completed: Boolean)

@Serializable
private data class TodoDetail(val todo: RemoteTodo)

internal suspend fun KwanwooApi.loadSelectedTodo(id: Long): RemoteTodo =
    authorizedGet("/api/todo/$id").body<TodoDetail>().todo

internal suspend fun KwanwooApi.loadTodos(completed: Boolean?, due: TodoDueFilter?, page: Int): TodoPage =
    authorizedRequest("/api/todo") {
        parameter("page", page)
        completed?.let { parameter("completed", it) }
        due?.let { parameter("due", it.name) }
    }.body()

private fun validatePeriod(start: String?, due: String?, frequency: TodoFrequency? = null) {
    if (start == null) return
    if (frequency != null) throw ApiException("반복 할 일에는 기간을 지정할 수 없습니다.")
    if (due == null || due < start) throw ApiException("시작일과 같거나 늦은 종료일을 선택해 주세요.")
}

internal suspend fun KwanwooApi.createTodo(
    content: String, dueDate: String?, source: TodoSource? = null, frequency: TodoFrequency? = null, startDate: String? = null,
) {
    validatePeriod(startDate, dueDate, frequency)
    val path = if (frequency == null) "/api/todo" else "/api/todo/series"
    if (frequency != null) {
        if (dueDate == null) throw ApiException("반복할 첫 마감일을 선택해주세요")
        if (!supports(MobileFeature.RECURRING_TODOS)) throw ApiException("서버가 반복 할 일을 지원하지 않습니다")
    }
    authorizedPost(path, TodoRequest(content.trim(), dueDate, source?.boardId, source?.roomId, source?.messageId, frequency, startDate))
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

internal suspend fun KwanwooApi.updateTodoDueDate(id: Long, dueDate: String?, startDate: String? = null) {
    validatePeriod(startDate, dueDate)
    authorizedRequest("/api/todo/$id/due-date", HttpMethod.Patch) {
        setBody(buildJsonObject {
            put("startDate", startDate?.let(::JsonPrimitive) ?: JsonNull)
            put("dueDate", dueDate?.let(::JsonPrimitive) ?: JsonNull)
        })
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
