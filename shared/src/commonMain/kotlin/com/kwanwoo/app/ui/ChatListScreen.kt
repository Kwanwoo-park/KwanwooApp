package com.kwanwoo.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ChatListScreen(
    contentPadding: PaddingValues,
    rooms: List<com.kwanwoo.app.ui.model.ChatRoom>,
    isLoading: Boolean,
    errorMessage: String?,
    onRetry: () -> Unit,
    onOpenRoom: (com.kwanwoo.app.ui.model.ChatRoom) -> Unit,
    onCreateRoom: () -> Unit,
    onJoinRoom: () -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(contentPadding)) {
        item {
            AppHeader("채팅", trailing = {
                Row {
                    TextButton(onClick = onJoinRoom) { Text("참여") }
                    TextButton(onClick = onCreateRoom) { Text("방 만들기") }
                }
            })
        }
        if (!isLoading && errorMessage == null && rooms.isEmpty()) item {
            Text("참여 중인 채팅방이 없습니다", modifier = Modifier.padding(20.dp))
        }
        if (isLoading) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        if (errorMessage != null) item {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onRetry) { Text("다시 시도") }
            }
        }
        items(rooms, key = { it.roomId }) { room ->
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onOpenRoom(room) }.padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(room.name, Modifier.size(62.dp), Color(room.color), room.profileUrl)
                Column(modifier = Modifier.padding(start = 13.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(room.name, fontWeight = FontWeight.Bold)
                    Text(room.message, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(room.time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (room.unread > 0) {
                        Surface(color = MaterialTheme.colorScheme.error, shape = CircleShape) {
                            Text(room.unread.coerceAtMost(99).toString(), color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.padding(start = 94.dp))
        }
    }
}
