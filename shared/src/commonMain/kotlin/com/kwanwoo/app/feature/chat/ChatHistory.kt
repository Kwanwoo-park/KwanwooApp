package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.absoluteServerUrl
import com.kwanwoo.app.data.ChatMessageLoadResponse
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteChatMessage
import com.kwanwoo.app.data.nextPageIndex
import com.kwanwoo.app.data.serverLocalTime
import com.kwanwoo.app.ui.model.ChatMessage
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// A room's HTTP history, live updates and local actions share one ordered message store.
internal class ChatHistory(
    private val api: KwanwooApi,
    private val roomId: String,
    private val email: String?,
    private val confirmOwn: (String) -> Unit,
) {
    private val lock = Mutex()
    private val records = mutableStateMapOf<String, ChatMessage>()
    private val hidden = mutableStateMapOf<String, Unit>()
    // Capture a revision before each request. Socket updates must stay live while HTTP is pending.
    private var revision = 0L
    private val changedAt = mutableMapOf<String, Long>()
    private val pending = mutableMapOf<String, ChatMessageChange>()
    private var before: String? = null
    private var readId: String? = null
    private var lastReadAt by mutableStateOf<Instant?>(null)

    val activity = RoomActivity()
    val messages: Map<String, ChatMessage> get() = records
    val ordered by derivedStateOf { records.values.sortedWith(chatMessageOrder) }
    val unread by derivedStateOf { firstUnreadId(ordered, lastReadAt, readId) }
    var nextPage by mutableStateOf<Int?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set

    fun isRemoved(id: String): Boolean = id in hidden || records[id]?.deleted == true

    private suspend fun fetchPage(
        onIncoming: ((Int) -> Unit)?,
        request: suspend () -> ChatMessageLoadResponse,
        updateCursor: (ChatMessageLoadResponse) -> Unit = {},
    ): ChatMessageLoadResponse {
        val started = lock.withLock { revision }
        val page = request()
        lock.withLock {
            merge(page, started, onIncoming)
            updateCursor(page)
        }
        return page
    }

    suspend fun loadLatest(onIncoming: (Int) -> Unit): String? {
        val page = fetchPage(onIncoming, { api.loadChatPage(roomId) }) { result ->
            if (!loaded) {
                advanceCursor(0, result)
                readId = result.lastReadId
                lastReadAt = result.lastReadAt?.let(::serverLocalTime)
                loaded = true
            }
        }
        return page.message.maxWithOrNull(compareBy({ it.registerTime }, { it.id }))?.id
    }

    suspend fun loadOlder(pageIndex: Int) {
        val cursor = lock.withLock {
            if (nextPage != pageIndex) return
            before
        }
        fetchPage(null, { api.loadChatPage(roomId, pageIndex, before = cursor) }) { result ->
            if (nextPage == pageIndex) advanceCursor(pageIndex, result)
        }
    }

    private fun advanceCursor(pageIndex: Int, result: ChatMessageLoadResponse) {
        // Keyset pages can all return nextCursor=2. Only the changing "before" value identifies the next page.
        val previous = before
        before = result.before?.takeIf { it.isNotBlank() }
        nextPage = when {
            before == null -> nextPageIndex(pageIndex, result.nextCursor)
            before == previous || result.message.isEmpty() || result.nextCursor == 0 -> null
            else -> pageIndex + 1
        }
    }

    suspend fun catchUpAfter(lastSeenId: String?, onIncoming: (Int) -> Unit) {
        if (lastSeenId == null) {
            loadLatest(onIncoming)
            return
        }
        try {
            var cursor: String = lastSeenId
            while (true) {
                val missed = fetchPage(onIncoming, { api.loadMissedChat(roomId, cursor) })
                val next = missed.message.lastOrNull()?.id
                if (!missed.hasMore || next == null || next == cursor) break
                cursor = next
            }
        } catch (exception: ApiException) {
            if (exception.statusCode != 404) throw exception
            loadLatest(onIncoming)
        }
    }

    private fun merge(page: ChatMessageLoadResponse, started: Long, onIncoming: ((Int) -> Unit)?) {
        var count = 0
        for (message in page.message) {
            if (message.id in hidden) continue
            val images = page.img[message.id].orEmpty().map { it.imgSrc }
            if (store(message.toChatMessage(email, images), started)) count++
        }
        if (count > 0) onIncoming?.invoke(count)
    }

    private fun store(message: ChatMessage, started: Long = revision): Boolean {
        val item = resolveChanges(message, started)
        val isNew = records.put(item.id, item) == null
        if (item.mine) confirmOwn(item.id)
        return loaded && isNew && !item.mine && !item.deleted && (item.type == "TALK" || item.type == "IMAGE")
    }

    suspend fun receive(event: ChatRoomEvent, onIncoming: (Int) -> Unit) = lock.withLock {
        when (event) {
            ChatRoomEvent.PollUpdated -> activity.polls++
            is ChatRoomEvent.Changed -> applyChange(event.change)
            is ChatRoomEvent.Posted -> {
                val message = event.message
                if (message.id in records || message.id in hidden) return@withLock
                activity.posted(message.type)
                if (store(message.toChatMessage(email))) onIncoming(1)
            }
        }
    }

    private fun applyChange(change: ChatMessageChange) {
        val id = change.id
        if (id in hidden) return
        changedAt[id] = ++revision
        if (change.action == "DELETED_FOR_ALL") activity.removeMessage(id)
        val current = records[id]
        if (current != null) {
            records[id] = current.withChange(change)
        } else if (pending[id]?.action != "DELETED_FOR_ALL") {
            // Edits can arrive before the original broadcast. A deletion is final.
            pending[id] = change
        }
    }

    private fun resolveChanges(item: ChatMessage, started: Long): ChatMessage {
        // A delayed HTTP page must not undo a deletion received over the socket.
        val known = records[item.id]
        if (known?.deleted == true) return known
        val newerChange = (changedAt[item.id] ?: 0L) > started
        if (known != null && !item.deleted && !item.censored && (newerChange || known.edited && !item.edited)) return known
        val change = pending.remove(item.id) ?: return item
        if (change.action == "UPDATED" && (item.censored || item.edited && !newerChange)) return item
        return item.withChange(change)
    }

    suspend fun confirm(receipt: RemoteChatMessage): Unit = lock.withLock {
        if (receipt.id in hidden) return@withLock
        val item = records[receipt.id] ?: receipt.toChatMessage(email)
        store(item.copy(mine = true))
    }

    suspend fun referenceIndex(id: String): Int {
        val started = lock.withLock {
            checkVisible(id)
            if (id in records) return ordered.indexOfFirst { it.id == id }
            revision
        }
        val result = api.loadChatReference(roomId, id)
        val images = result.img[id].orEmpty().map { it.imgSrc }
        return lock.withLock {
            checkVisible(id)
            if (id !in records) records[id] = resolveChanges(result.message.toChatMessage(email, images), started)
            ordered.indexOfFirst { it.id == id }
        }
    }

    private fun checkVisible(id: String) {
        if (id in hidden) throw ApiException("원본 메시지를 볼 수 없습니다", 404)
    }

    suspend fun edit(id: String, text: String, isAdmin: Boolean) {
        val body = text.trim()
        val started = lock.withLock { revision }
        api.editChatMessage(id, body)
        lock.withLock {
            if ((changedAt[id] ?: 0L) <= started) applyChange(ChatMessageChange(id, "UPDATED", body, isAdmin))
        }
    }

    suspend fun reset() {
        lock.withLock {
            records.clear()
            pending.clear()
            changedAt.clear()
            before = null
            loaded = false
        }
        loadLatest {}
    }

    suspend fun applyRemote(event: ClientEvent) {
        if (event.action == "RESET") { activity.reconnected(); reset(); return }
        if (event.action == "ROOM") { activity.membersChanged(); return }
        val id = event.id?.takeIf { roomIdentifier.matches(it) } ?: return
        when (event.action) {
            "HIDDEN" -> lock.withLock {
                hidden[id] = Unit
                activity.removeMessage(id)
                pending.remove(id)
                records.remove(id)
            }
            "DELETED_FOR_ALL" -> lock.withLock {
                if (records[id]?.deleted != true) applyChange(ChatMessageChange(id, event.action, "삭제된 메시지입니다"))
            }
            "UPDATED" -> if (!isRemoved(id) && id in records) {
                val result = api.loadChatReference(roomId, id).message
                lock.withLock { applyChange(ChatMessageChange(id, "UPDATED", result.message, result.editedByAdmin)) }
            }
            "READ" -> if (event.mine) lock.withLock {
                val time = records[id]?.registeredAt?.let(::serverLocalTime)
                if (time != null) {
                    readId = id
                    lastReadAt = time
                }
            }
        }
    }

    suspend fun delete(id: String, forEveryone: Boolean, isAdmin: Boolean) {
        api.deleteChatMessage(id, forEveryone)
        lock.withLock {
            if (forEveryone) {
                val body = if (isAdmin) "관리자에 의해 삭제된 메시지입니다" else "삭제된 메시지입니다"
                applyChange(ChatMessageChange(id, "DELETED_FOR_ALL", body))
            } else {
                activity.removeMessage(id)
                hidden[id] = Unit
                pending.remove(id)
                changedAt.remove(id)
                records.remove(id)
            }
        }
    }
}

private val chatMessageOrder = compareByDescending<ChatMessage> { it.registeredAt }.thenByDescending { it.id }

internal fun firstUnreadId(newestFirst: List<ChatMessage>, lastReadAt: Instant?, readId: String? = null): String? {
    if (lastReadAt == null) return null
    return newestFirst.lastOrNull { message ->
        !message.mine && serverLocalTime(message.registeredAt)?.let { it > lastReadAt || (it == lastReadAt && readId != null && message.id > readId) } == true
    }?.id
}

private fun RemoteChatMessage.toChatMessage(email: String?, imageUrls: List<String> = emptyList()) = ChatMessage(
    id = id,
    sender = member?.name.orEmpty(),
    body = message,
    time = registerTime.substringAfter('T', "").take(5),
    mine = email != null && senderEmail == email,
    edited = edited,
    deleted = status == "DELETED_FOR_ALL",
    registeredAt = registerTime,
    type = type,
    images = if (status == "DELETED_FOR_ALL") emptyList() else (list + imageUrls).distinct().map { it.absoluteServerUrl() },
    replyToId = replyToId,
    sharedBoardId = sharedBoardId.takeUnless { status == "DELETED_FOR_ALL" },
    censored = censored || message == CENSORED_CHAT_TEXT,
    editedByAdmin = editedByAdmin,
    author = member,
)
