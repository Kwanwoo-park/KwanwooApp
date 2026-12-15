package com.kwanwoo.app.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.CENSORED_CHAT_TEXT
import com.kwanwoo.app.data.ChatMessageChange
import com.kwanwoo.app.data.ChatMessageLoadResponse
import com.kwanwoo.app.data.ChatRoomEvent
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteChatMessage
import com.kwanwoo.app.data.absoluteServerUrl
import com.kwanwoo.app.data.deleteChatMessage
import com.kwanwoo.app.data.editChatMessage
import com.kwanwoo.app.data.loadChatPage
import com.kwanwoo.app.data.loadChatReference
import com.kwanwoo.app.data.loadMissedChat
import com.kwanwoo.app.data.nextPageIndex
import com.kwanwoo.app.data.serverLocalTime
import com.kwanwoo.app.ui.model.ChatMessage
import com.kwanwoo.app.ui.model.withChange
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
    private val pending = mutableMapOf<String, ChatMessageChange>()
    private var lastReadAt by mutableStateOf<Instant?>(null)

    val activity = RoomActivity()
    val messages: Map<String, ChatMessage> get() = records
    val ordered by derivedStateOf { records.values.sortedWith(chatMessageOrder) }
    val unread by derivedStateOf { firstUnreadId(ordered, lastReadAt) }
    var nextPage by mutableStateOf<Int?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set

    fun isRemoved(id: String): Boolean = id in hidden || records[id]?.deleted == true

    suspend fun loadLatest(onIncoming: (Int) -> Unit): String? = lock.withLock {
        val page = api.loadChatPage(roomId)
        merge(page, onIncoming)
        if (!loaded) {
            lastReadAt = page.lastReadAt?.let(::serverLocalTime)
            nextPage = nextPageIndex(0, page.nextCursor)
            loaded = true
        }
        page.message.maxWithOrNull(compareBy({ it.registerTime }, { it.id }))?.id
    }

    suspend fun loadOlder(pageIndex: Int) = lock.withLock {
        val page = api.loadChatPage(roomId, pageIndex)
        merge(page)
        nextPage = nextPageIndex(pageIndex, page.nextCursor)
    }

    suspend fun catchUpAfter(lastSeenId: String?, onIncoming: (Int) -> Unit) {
        if (lastSeenId == null) {
            loadLatest(onIncoming)
            return
        }
        try {
            lock.withLock {
                var cursor: String = lastSeenId
                while (true) {
                    val missed = api.loadMissedChat(roomId, cursor)
                    merge(missed, onIncoming)
                    val next = missed.message.lastOrNull()?.id
                    if (!missed.hasMore || next == null || next == cursor) break
                    cursor = next
                }
            }
        } catch (exception: ApiException) {
            if (exception.statusCode != 404) throw exception
            loadLatest(onIncoming)
        }
    }

    private fun merge(page: ChatMessageLoadResponse, onIncoming: ((Int) -> Unit)? = null) {
        var count = 0
        for (message in page.message) {
            if (message.id in hidden) continue
            val images = page.img[message.id].orEmpty().map { it.imgSrc }
            if (store(message.toChatMessage(email, images))) count++
        }
        if (count > 0) onIncoming?.invoke(count)
    }

    private fun store(message: ChatMessage): Boolean {
        val item = resolveChanges(message)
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
        if (change.action == "DELETED_FOR_ALL") activity.removeMessage(id)
        val current = records[id]
        if (current != null) {
            records[id] = current.withChange(change)
        } else if (pending[id]?.action != "DELETED_FOR_ALL") {
            // Edits can arrive before the original broadcast. A deletion is final.
            pending[id] = change
        }
    }

    private fun resolveChanges(item: ChatMessage): ChatMessage {
        // A delayed HTTP page must not undo a deletion received over the socket.
        val known = records[item.id]
        if (known?.deleted == true) return known
        val change = pending.remove(item.id) ?: return item
        if (change.action == "UPDATED" && (item.edited || item.censored)) return item
        return item.withChange(change)
    }

    suspend fun confirm(receipt: RemoteChatMessage): Unit = lock.withLock {
        if (receipt.id in hidden) return@withLock
        val item = records[receipt.id] ?: receipt.toChatMessage(email)
        store(item.copy(mine = true))
    }

    suspend fun referenceIndex(id: String): Int = lock.withLock {
        if (id in hidden) throw ApiException("원본 메시지를 볼 수 없습니다", 404)
        if (id !in records) {
            val result = api.loadChatReference(roomId, id)
            val images = result.img[id].orEmpty().map { it.imgSrc }
            records[id] = resolveChanges(result.message.toChatMessage(email, images))
        }
        ordered.indexOfFirst { it.id == id }
    }

    suspend fun edit(id: String, text: String, isAdmin: Boolean) = lock.withLock {
        val body = text.trim()
        api.editChatMessage(id, body)
        applyChange(ChatMessageChange(id, "UPDATED", body, isAdmin))
    }

    suspend fun delete(id: String, forEveryone: Boolean, isAdmin: Boolean): Unit = lock.withLock {
        api.deleteChatMessage(id, forEveryone)
        if (forEveryone) {
            val body = if (isAdmin) "관리자에 의해 삭제된 메시지입니다" else "삭제된 메시지입니다"
            applyChange(ChatMessageChange(id, "DELETED_FOR_ALL", body))
        } else {
            activity.removeMessage(id)
            hidden[id] = Unit
            pending.remove(id)
            records.remove(id)
        }
    }
}

private val chatMessageOrder = compareByDescending<ChatMessage> { it.registeredAt }.thenByDescending { it.id }

internal fun firstUnreadId(newestFirst: List<ChatMessage>, lastReadAt: Instant?): String? {
    if (lastReadAt == null) return null
    return newestFirst.lastOrNull { message ->
        !message.mine && serverLocalTime(message.registeredAt)?.let { it > lastReadAt } == true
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
