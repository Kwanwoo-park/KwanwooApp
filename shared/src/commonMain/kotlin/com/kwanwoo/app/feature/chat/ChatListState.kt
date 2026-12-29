package com.kwanwoo.app.feature.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kwanwoo.app.core.navigation.AppNavigation
import com.kwanwoo.app.core.navigation.MemberProfileState
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.ui.model.ChatRoom
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.ui.model.toUiChatRoom
import com.kwanwoo.app.ui.requestError

internal class ChatListState(
    private val api: KwanwooApi,
    private val navigation: AppNavigation,
    private val onUnauthorized: () -> Unit,
) {
    var rooms by mutableStateOf(emptyList<ChatRoom>())
        private set
    var preferences by mutableStateOf(emptyMap<String, RoomPreference>())
        private set
    var adminRooms by mutableStateOf(emptyList<AdminChatRoom>())
        private set
    var current by mutableStateOf<ChatRoom?>(null)
        private set
    var sourceMessageId by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var openingDirect by mutableStateOf(false)
        private set
    var revision by mutableIntStateOf(0)
        private set

    var adminQuery by mutableStateOf("")
        private set
    var adminPage by mutableIntStateOf(0)
        private set
    var hasMoreRooms by mutableStateOf(false)
        private set

    fun refresh() {
        revision++
    }

    fun showAdminRooms(query: String, page: Int) {
        adminQuery = query.trim()
        adminPage = page.coerceAtLeast(0)
        refresh()
    }

    fun clearAdminRooms() {
        adminRooms = emptyList()
        hasMoreRooms = false
        adminQuery = ""
        adminPage = 0
    }

    suspend fun load(member: RemoteMember?, fetchMember: suspend () -> Unit) {
        loading = true
        error = null
        try {
            if (member == null) {
                fetchMember()
            } else if (member.role == "ADMIN") {
                val result = api.adminRoomPage(adminQuery, adminPage)
                adminRooms = result.rows
                hasMoreRooms = result.hasNext
            } else {
                rooms = api.loadChatRooms().map { it.toUiChatRoom() }
                preferences = api.roomPreferences().associateBy { it.roomId }
            }
        } catch (exception: Exception) {
            error = exception.requestError("채팅 목록을 불러오지 못했습니다", onUnauthorized)
        } finally {
            loading = false
        }
    }

    fun open(room: ChatRoom, messageId: String? = null) {
        sourceMessageId = messageId
        current = room
        navigation.openChatRoom()
    }

    suspend fun createOrJoin(action: RoomAction, value: String): ChatRoom? {
        val room = when (action) {
            RoomAction.CREATE -> api.createGroupRoom(value, knownRoomIds())
            RoomAction.JOIN -> api.joinRoom(value)
        }
        refresh()
        return room?.toUiChatRoom()
    }

    private fun knownRoomIds(): Set<String> = buildSet {
        rooms.mapTo(this) { it.roomId }
        adminRooms.mapTo(this) { it.roomId }
    }

    suspend fun openAdmin(roomId: String) {
        try {
            open(api.openAdminRoom(roomId).toUiChatRoom())
        } catch (exception: ApiException) {
            if (exception.statusCode == 404) refresh()
            throw exception
        }
    }

    suspend fun openDirect(profile: MemberProfileState) {
        if (openingDirect) return
        openingDirect = true
        try {
            val member = profile.member
            val room = api.createDirectChat(member.email).toUiChatRoom()
            if (navigation.screen == Screen.MemberDetail && navigation.memberProfile === profile) {
                open(room.copy(name = member.name))
            }
        } finally {
            openingDirect = false
        }
    }

    suspend fun findJoinedRoom(roomId: String): ChatRoom? =
        api.loadChatRooms().firstOrNull { it.roomId == roomId }?.toUiChatRoom()

    fun leave(roomId: String) {
        api.offline?.remove("chat:$roomId")
        rooms = rooms.filterNot { it.roomId == roomId }
        preferences = preferences - roomId
        if (current?.roomId != roomId) return
        current = null
        sourceMessageId = null
        if (navigation.screen == Screen.ChatRoom) navigation.leaveChatRoom()
    }
}
