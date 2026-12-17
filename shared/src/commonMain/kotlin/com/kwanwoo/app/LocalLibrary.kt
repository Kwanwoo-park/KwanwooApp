package com.kwanwoo.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.storage.EditorDraftStore
import com.kwanwoo.app.core.storage.rememberDraftStore
import com.kwanwoo.app.data.SavedReading
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.feature.memo.loadMemo
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.ui.requestError
import kotlin.time.Instant

private fun displayTime(epoch: Long): String {
    if (epoch <= 0) return "이전 초안"
    val local = Instant.fromEpochMilliseconds(epoch + 9 * 3600_000L).toString()
    return local.take(16).replace("T", " ") + " KST"
}

@Composable
internal fun AppState.LocalLibrary() {
    val store = rememberDraftStore()
    val cache = api.offline
    val owner = currentMember?.id ?: cache?.owner
    key(owner) { LibraryContent(store, owner) }
}

private suspend fun AppState.openDraft(row: DraftRow): String? {
    when (row) {
        is DraftRow.Board -> navigation.openScreen(Screen.Write)
        is DraftRow.Memo -> {
            val original = row.draft.id?.let { api.loadMemo(it) }
            features.add(FeatureRoute.LocalMemo(row.draft, original))
        }
        is DraftRow.Chat -> {
            val room = chats.findJoinedRoom(row.roomId) ?: return "참여 중인 채팅방을 찾을 수 없습니다."
            chats.open(room)
        }
    }
    return null
}

@Composable
private fun AppState.LibraryContent(store: EditorDraftStore, owner: Long?) {
    val cache = api.offline?.takeIf { owner != null && it.owner == owner }
    var offline by remember { mutableStateOf(false) }
    var drafts by remember(store) { mutableStateOf(owner?.let { draftRows(store, it) }.orEmpty()) }
    var deleting by remember { mutableStateOf<DraftRow?>(null) }
    var opening by remember { mutableStateOf<DraftRow?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val saved = cache?.readings.orEmpty()

    LaunchedEffect(opening) {
        val row = opening ?: return@LaunchedEffect
        try {
            error = openDraft(row)
        } catch (e: Exception) {
            error = e.requestError("초안을 열 수 없습니다. 연결을 확인해 주세요.", ::sessionExpired)
        } finally {
            opening = null
        }
    }
    FeaturePage("내 기기 보관함", navigation::closeFeature) {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!offline, { offline = false }, { Text("작성 중 · " + drafts.size) })
            FilterChip(offline, { offline = true }, { Text("오프라인 · " + saved.size) })
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            if (offline) {
                item { Text("최근 열어 본 메모와 할 일, 대화의 기기 저장본입니다. 최신 내용과 다를 수 있으며 로그아웃하면 삭제됩니다.") }
                items(saved, key = { it.key }) { entry ->
                    ReadingCard(
                        entry = entry,
                        expanded = selected == entry.key,
                        onToggle = { selected = if (selected == entry.key) null else entry.key },
                        onDelete = { cache?.remove(entry.key) },
                    )
                }
            } else {
                if (drafts.isEmpty()) item { Text("작성 중인 초안이 없습니다.") }
                items(drafts) { row ->
                    DraftCard(row, enabled = opening == null, onOpen = { opening = row }, onDelete = { deleting = row })
                }
            }
        }
    }
    deleting?.let { row ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("기기 초안을 삭제할까요?") },
            text = { Text("아직 전송하지 않은 내용과 임시 첨부 파일이 삭제됩니다.") },
            confirmButton = {
                TextButton(onClick = {
                    if (owner != null) {
                        row.delete(store, owner)
                        drafts = draftRows(store, owner)
                    }
                    deleting = null
                }) { Text("삭제") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("취소") } },
        )
    }
}

@Composable
private fun ReadingCard(entry: SavedReading, expanded: Boolean, onToggle: () -> Unit, onDelete: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium)
            Text(displayTime(entry.updated), style = MaterialTheme.typography.labelSmall)
            Text(entry.body, maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
            Row {
                TextButton(onClick = onToggle) { Text(if (expanded) "접기" else "전체 보기") }
                TextButton(onClick = onDelete) { Text("기기에서 삭제") }
            }
        }
    }
}

@Composable
private fun DraftCard(row: DraftRow, enabled: Boolean, onOpen: () -> Unit, onDelete: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(row.type.label + " · " + displayTime(row.updated), style = MaterialTheme.typography.labelMedium)
            Text(row.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row {
                TextButton(enabled = enabled, onClick = onOpen) { Text("이어서 작성") }
                TextButton(enabled = enabled, onClick = onDelete) { Text("초안 삭제") }
            }
        }
    }
}
