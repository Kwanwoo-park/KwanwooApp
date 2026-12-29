package com.kwanwoo.app.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kwanwoo.app.design.PagingButtons
import com.kwanwoo.app.design.AppHeader
import com.kwanwoo.app.design.Avatar
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.ui.model.ChatRoom
import kotlinx.coroutines.launch

@Composable
internal fun ChatListScreen(
    api: com.kwanwoo.app.data.KwanwooApi,
    contentPadding: PaddingValues,
    rooms: List<ChatRoom>,
    selectedRoomId: String?,
    adminRooms: List<AdminChatRoom>?,
    query: String,
    page: Int,
    hasNext: Boolean,
    onPage: (String, Int) -> Unit,
    isLoading: Boolean,
    errorMessage: String?,
    onRefresh: () -> Unit,
    onOpenRoom: (ChatRoom) -> Unit,
    onOpenAdminRoom: suspend (String) -> Unit,
    onRoomAction: (RoomAction) -> Unit,
    preferences: Map<String, RoomPreference>,
    onManage: (() -> Unit)?,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var archived by remember { mutableStateOf(false) }
    var roomFilter by remember { mutableStateOf("") }
    val term = roomFilter.trim()
    val visible = rooms.filter { room ->
        (preferences[room.roomId]?.placement == "ARCHIVED") == archived &&
            (term.isBlank() || room.name.contains(term, ignoreCase = true) ||
                room.participants.any { it.name.contains(term, ignoreCase = true) })
    }
        .sortedByDescending { preferences[it.roomId]?.placement == "PINNED" }
    Column(Modifier.fillMaxSize().padding(contentPadding).background(MaterialTheme.colorScheme.surface)) {
        AppHeader(if (adminRooms != null) "채팅방 목록" else if (archived) "보관된 채팅" else "채팅", trailing = {
            ClientTools(api)
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, "채팅 메뉴") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (adminRooms != null) {
                        DropdownMenuItem(text = { Text("새로고침") }, onClick = { menuOpen = false; onRefresh() })
                    }
                    if (onManage != null) {
                        DropdownMenuItem(text = { Text("채팅 관리 · 예약") }, onClick = {
                            menuOpen = false
                            onManage()
                        })
                        if (adminRooms == null) DropdownMenuItem(text = { Text(if (archived) "전체 채팅" else "보관된 채팅") }, onClick = {
                            menuOpen = false
                            archived = !archived
                        })
                    }
                    RoomAction.entries.forEach { action ->
                        DropdownMenuItem(text = { Text(action.title) }, onClick = {
                            menuOpen = false
                            onRoomAction(action)
                        })
                    }
                }
            }
        })
        HorizontalDivider()
        if (isLoading) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        if (errorMessage != null) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                FeatureError(errorMessage, onRefresh)
            }
        }
        if (adminRooms == null) {
            OutlinedTextField(roomFilter, { roomFilter = it.take(100) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                label = { Text("채팅방 또는 참여자 이름 검색") },
                trailingIcon = { if (roomFilter.isNotEmpty()) TextButton(onClick = { roomFilter = "" }) { Text("지우기") } })
        }
        if (adminRooms != null) {
            var input by remember(query) { mutableStateOf(query) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    input, { if (it.length <= 100) input = it }, singleLine = true,
                    modifier = Modifier.weight(1f), label = { Text("방 이름 또는 방 ID") },
                )
                TextButton(enabled = !isLoading, onClick = { onPage(input, 0) }) { Text("검색") }
                if (query.isNotBlank()) TextButton(enabled = !isLoading, onClick = { onPage("", 0) }) { Text("초기화") }
            }
            if (!isLoading && errorMessage == null) {
                if (page > 0 || hasNext) {
                    PagingButtons(
                        hasPrevious = page > 0,
                        hasNext = hasNext,
                        onPrevious = { onPage(query, page - 1) },
                        onNext = { onPage(query, page + 1) },
                        arrangement = Arrangement.Center,
                    ) { Text("${page + 1}페이지") }
                }
                AdminChatTable(adminRooms, onOpenAdminRoom)
            }
        } else LazyColumn(Modifier.weight(1f)) {
            if (!isLoading && errorMessage == null && visible.isEmpty()) item {
                Text(if (term.isNotBlank()) "검색 결과가 없습니다" else if (archived) "보관된 채팅방이 없습니다" else "참여 중인 채팅방이 없습니다", modifier = Modifier.padding(20.dp))
            }
            items(visible, key = { it.roomId }) { room ->
                if (preferences[room.roomId]?.placement == "PINNED") {
                    Text("고정", Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                }
                ChatListRow(room, selected = room.roomId == selectedRoomId) { onOpenRoom(room) }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun AdminChatTable(rooms: List<AdminChatRoom>, onOpen: suspend (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var openingId by remember { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    fun openRoom(roomId: String) {
        if (openingId != null) return
        openingId = roomId
        scope.launch {
            try {
                onOpen(roomId)
            } finally {
                openingId = null
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val tableWidth = maxOf(maxWidth, 520.dp)
        val needsScroll = maxWidth < tableWidth
        Column {
            if (needsScroll) {
                Text(
                    "표를 좌우로 밀어 전체 내용을 확인할 수 있어요.", Modifier.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
            }
            Column(Modifier.horizontalScroll(rememberScrollState()).width(tableWidth)) {
                ChatTableRow(
                    "방 번호", "방 이름", "참여 인원",
                    Modifier.background(colors.surfaceVariant).semantics { heading() }, header = true,
                )
                LazyColumn {
                    if (rooms.isEmpty()) item { Text("채팅방이 없습니다", Modifier.padding(16.dp)) }
                    items(rooms, key = { it.roomId }) { room ->
                        val background = if (room.number % 2 == 0) colors.surface else colors.surfaceContainerLow
                        ChatTableRow(
                            room.number.toString(), room.name, room.participantCount.toString(),
                            Modifier.background(background).clickable(enabled = openingId == null, role = Role.Button) {
                                openRoom(room.roomId)
                            },
                            opening = openingId == room.roomId,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatTableRow(
    number: String, name: String, count: String, modifier: Modifier, header: Boolean = false, opening: Boolean = false,
) {
    val style = if (header) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(number, Modifier.weight(2f), style = style)
        Row(
            Modifier.weight(5f).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                name, Modifier.weight(1f, fill = false), style = style,
                color = if (header) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
            )
            if (opening) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        }
        Text(count, Modifier.weight(3f), style = style)
    }
    HorizontalDivider()
}

@Composable
private fun ChatListRow(room: ChatRoom, selected: Boolean, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 84.dp)
            .background(when {
                selected -> colors.primaryContainer
                room.unread > 0 -> colors.surfaceVariant
                else -> colors.surface
            })
            .clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (room.participants.size < 2) {
            Avatar(room.name, Modifier.size(54.dp), imageUrl = room.participants.firstOrNull()?.profile)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
                room.participants.take(3).forEach { member ->
                    Avatar(member.name, Modifier.size(34.dp), imageUrl = member.profile)
                }
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(room.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(room.message, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
            if (room.time.isNotBlank()) {
                Text(room.time, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
        if (room.unread > 0) {
            Surface(color = colors.error, shape = CircleShape) {
                val unread = if (room.unread > 99) "99+" else room.unread.toString()
                Text(unread, color = colors.onError, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }
}
