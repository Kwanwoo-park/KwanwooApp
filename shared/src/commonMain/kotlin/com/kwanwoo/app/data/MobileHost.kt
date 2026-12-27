package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.createHttpClient
import com.kwanwoo.app.feature.chat.CallController
import com.kwanwoo.app.feature.todo.TodoDueFilter
import com.kwanwoo.app.feature.todo.loadTodos
import io.ktor.client.HttpClient
import kotlin.time.Clock
import kotlin.uuid.Uuid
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

@Serializable
internal data class WidgetTodo(val title: String, val due: String, val start: String? = null)

@Serializable
internal data class TodoSnapshot(val memberId: Long, val updated: Long, val items: List<WidgetTodo>)

private const val SNAPSHOT_NAME = "todos.json"
private const val MAX_SEED_AGE_MS = 86_400_000L

data class WidgetPreview(val updated: Long, val today: List<String>, val overdue: List<String>)

internal fun widgetPreview(folder: Path, today: String): WidgetPreview? {
    val snapshot = readSnapshot(Path(folder, SNAPSHOT_NAME)) ?: return null
    return WidgetPreview(
        updated = snapshot.updated,
        today = snapshot.items.filter { (it.start ?: it.due) <= today && today <= it.due }.map { it.title },
        overdue = snapshot.items.filter { it.due < today }.map { it.title },
    )
}

internal class MobileHost(
    source: TokenStore, folder: Path?,
    private val widgetInstalled: () -> Boolean,
    transport: HttpClient = createHttpClient(),
    private val reloadWidget: () -> Unit,
) {
    val inbox = folder?.let { Path(it, "inbox") }
    private val snapshot = folder?.let { Path(it, SNAPSHOT_NAME) }
    private val widgetLock = Mutex()
    val tokens: TokenStore = object : TokenStore by source {
        override fun clear() {
            source.clear()
            clearWidget()
        }
    }
    val api = KwanwooApi(tokens, transport).apply { offline = (source as? VaultTokenStore)?.offline }

    val calls by lazy { CallController(api) }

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
        if (!widgetInstalled() && !needsSeed(file, memberId)) return@withLock true
        val version = api.sessionRevision()
        try {
            val owner = memberId ?: api.me().id
            val items = TodoDueFilter.entries.flatMap { filter -> api.loadTodos(false, filter, 0).list }
                .distinctBy { it.id }.mapNotNull { task -> task.dueDate?.let { WidgetTodo(task.content, it, task.startDate) } }
            val data = TodoSnapshot(owner, Clock.System.now().toEpochMilliseconds(), items)
            api.inSession(version) {
                writeSnapshot(file, data)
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

// Seed newly added widgets before the system schedules their first refresh.
private fun needsSeed(file: Path, memberId: Long?): Boolean {
    if (memberId == null) return false
    val cached = readSnapshot(file) ?: return true
    val age = Clock.System.now().toEpochMilliseconds() - cached.updated
    return cached.memberId != memberId || age >= MAX_SEED_AGE_MS
}

private fun writeSnapshot(file: Path, data: TodoSnapshot) {
    val folder = requireNotNull(file.parent)
    SystemFileSystem.createDirectories(folder)
    val temporary = Path(folder, "todos-${Uuid.random()}.tmp")
    try {
        SystemFileSystem.sink(temporary).buffered().use { it.writeString(Json.encodeToString(data)) }
        SystemFileSystem.atomicMove(temporary, file)
    } finally {
        SystemFileSystem.delete(temporary, mustExist = false)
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
