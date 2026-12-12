package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.uuid.Uuid

@Serializable
internal data class WidgetTodo(val title: String, val due: String)

@Serializable
internal data class TodoSnapshot(val memberId: Long, val updated: Long, val items: List<WidgetTodo>)

internal class MobileHost(
    source: TokenStore, folder: Path?,
    private val widgetInstalled: () -> Boolean,
    transport: HttpClient = createHttpClient(),
    private val reloadWidget: () -> Unit,
) {
    val inbox = folder?.let { Path(it, "inbox") }
    private val snapshot = folder?.let { Path(it, "todos.json") }
    private val widgetLock = Mutex()
    val tokens: TokenStore = object : TokenStore by source {
        override fun clear() {
            source.clear()
            clearWidget()
        }
    }
    val api = KwanwooApi(tokens, transport)

    fun selectMember(memberId: Long) {
        val file = snapshot ?: return
        if (SystemFileSystem.exists(file) && readSnapshot(file)?.memberId != memberId) clearWidget()
    }

    fun clearWidget() {
        val file = snapshot ?: return
        if (SystemFileSystem.exists(file)) {
            SystemFileSystem.delete(file, mustExist = false)
            reloadWidget()
        }
    }

    suspend fun refreshWidget(memberId: Long? = null): Boolean = widgetLock.withLock {
        val file = snapshot ?: return@withLock false
        if (!tokens.hasSession()) {
            clearWidget()
            return@withLock true
        }
        if (!widgetInstalled()) {
            // Seed newly added widgets even when the system has not scheduled their first refresh yet.
            val cached = readSnapshot(file)
            if (memberId == null || cached != null && cached.memberId == memberId &&
                Clock.System.now().toEpochMilliseconds() - cached.updated < 86_400_000L) return@withLock true
        }
        val version = api.sessionRevision()
        try {
            val owner = memberId ?: api.me().id
            val items = TodoDueFilter.entries.flatMap { filter -> api.loadTodos(false, filter, 0).list }
                .distinctBy { it.id }.mapNotNull { task -> task.dueDate?.let { WidgetTodo(task.content, it) } }
            val data = TodoSnapshot(owner, Clock.System.now().toEpochMilliseconds(), items)
            api.inSession(version) {
                SystemFileSystem.createDirectories(requireNotNull(file.parent))
                val temporary = Path(requireNotNull(file.parent), "todos-${Uuid.random()}.tmp")
                try {
                    SystemFileSystem.sink(temporary).buffered().use { it.writeString(Json.encodeToString(data)) }
                    SystemFileSystem.atomicMove(temporary, file)
                } finally {
                    SystemFileSystem.delete(temporary, mustExist = false)
                }
                reloadWidget()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ApiException) {
            if (error.statusCode in setOf(401, 403)) api.inSession(version, ::clearWidget)
            false
        } catch (_: Exception) {
            // Keep the last snapshot on a temporary network failure.
            false
        }
    }
}

private fun readSnapshot(file: Path): TodoSnapshot? = runCatching {
    SystemFileSystem.source(file).buffered().use { Json.decodeFromString<TodoSnapshot>(it.readString()) }
}.getOrNull()

internal val todoChanges = MutableStateFlow(0L)
internal fun todoChanged() = todoChanges.update { it + 1 }

internal val widgetLink = MutableStateFlow<TodoDueFilter?>(null)
fun openTodoWidget(filter: String) {
    widgetLink.value = when (filter) {
        "today" -> TodoDueFilter.TODAY
        "overdue" -> TodoDueFilter.OVERDUE
        else -> return
    }
}

@Composable
internal expect fun rememberMobileHost(): MobileHost
