package com.kwanwoo.app.feature.memo

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.storage.rememberDraftStore
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.AppHeader
import com.kwanwoo.app.design.LocalDarkTheme
import com.kwanwoo.app.feature.account.groupedDigits
import com.kwanwoo.app.ui.SystemBackHandler
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid

@Composable
internal fun MemoScreen(api: KwanwooApi, memberId: Long, onBack: () -> Unit, onUnauthorized: () -> Unit, toPost: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var pinnedOnly by remember { mutableStateOf(false) }
    var color by remember { mutableStateOf<MemoColor?>(null) }
    var page by remember(query, pinnedOnly, color) { mutableIntStateOf(0) }
    var memoList by remember(query, pinnedOnly, color) { mutableStateOf(emptyList<RemoteMemoSummary>()) }
    var lastPage by remember(query, pinnedOnly, color) { mutableStateOf<MemoPage?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var opening by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var selectedMemo by remember { mutableStateOf<RemoteMemo?>(null) }

    var local by remember { mutableStateOf<MemoDraft?>(null) }
    if (editorOpen) {
        MemoEditor(api, selectedMemo, memberId, onUnauthorized, local = local, toPost = toPost) {
            local = null
            editorOpen = false
            selectedMemo = null
            page = 0
            refresh++
        }
        return
    }
    val store = rememberDraftStore()
    val drafts = remember(store, memberId, refresh) { MemoDraft.list(store, memberId) }
    val draftsById = drafts.filter { it.id != null }.associateBy { it.id }
    val extraDrafts = if (query.isBlank() && !pinnedOnly && color == null) {
        drafts.filter { draft -> draft.id == null || memoList.none { it.id == draft.id } }
    } else emptyList()

    fun open(id: Long?, backup: MemoDraft?) {
        if (opening) return
        opening = true
        error = null
        scope.launch {
            try {
                selectedMemo = id?.let { api.loadMemo(it) }
                local = backup
                editorOpen = true
            } catch (exception: Exception) {
                val message = exception.requestError("메모를 열지 못했습니다", onUnauthorized)
                if (backup == null || exception is ApiException && exception.statusCode == 401) {
                    error = message
                } else {
                    // The recovery dialog will only offer a copy when the latest version is unknown.
                    selectedMemo = null
                    local = backup
                    editorOpen = true
                }
            } finally {
                opening = false
            }
        }
    }
    SystemBackHandler(onBack)

    LaunchedEffect(query, pinnedOnly, color, page, refresh) {
        loading = true
        error = null
        try {
            if (page == 0 && query.isNotBlank()) delay(250)
            val result = api.loadMemos(query.trim(), pinnedOnly, color, page)
            memoList = if (page == 0) result.content else (memoList + result.content).distinctBy { it.id }
            lastPage = result
        } catch (exception: Exception) {
            error = exception.requestError("메모를 불러오지 못했습니다", onUnauthorized)
        } finally {
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        AppHeader(
            title = "개인 메모",
            leading = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
            trailing = {
                IconButton(enabled = !loading && !opening, onClick = { page = 0; refresh++ }) {
                    Icon(Icons.Outlined.Refresh, "메모 목록 새로고침")
                }
                TextButton(enabled = !opening, onClick = {
                    local = MemoDraft(store, memberId, null, Uuid.random().toString())
                    editorOpen = true
                }) { Text("새 메모") }
            },
        )
        OutlinedTextField(
            value = query, onValueChange = { if (it.length <= 200) query = it }, singleLine = true,
            label = { Text("메모 검색") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { FilterChip(selected = pinnedOnly, onClick = { pinnedOnly = !pinnedOnly }, label = { Text("고정됨") }) }
            items(MemoColor.entries) { option ->
                MemoColorChip(option, color == option) { color = if (color == option) null else option }
            }
        }
        lastPage?.let { result ->
            val counts = listOfNotNull(
                result.totalCount?.let { "전체 ${it.groupedDigits()}개" },
                result.pinnedCount?.let { "고정 ${it.groupedDigits()}개" },
                result.matchedCount?.takeIf { query.isNotBlank() || pinnedOnly || color != null }?.let { "검색 결과 ${it.groupedDigits()}개" },
            )
            if (counts.isNotEmpty()) Text(counts.joinToString(" · "), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium)
        }
        if (loading || opening) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(it, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { refresh++ }) { Text("다시 시도") }
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(extraDrafts) { draft ->
                TextButton(enabled = !opening, onClick = { open(draft.id, draft) }) {
                    Text("기기 초안 · ${draft.label}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!loading && error == null && memoList.isEmpty() && extraDrafts.isEmpty()) {
                item { Text("표시할 메모가 없습니다") }
            }
            items(memoList, key = { it.id }) { memo ->
                Card(Modifier.fillMaxWidth().clickable(enabled = !opening) {
                    open(memo.id, draftsById[memo.id])
                }) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MemoColorDot(memo.color)
                            Text(memo.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            if (memo.id in draftsById) {
                                Text("기기 초안", style = MaterialTheme.typography.labelSmall)
                            }
                            if (memo.pinned) Text("고정됨", style = MaterialTheme.typography.labelSmall)
                        }
                        if (memo.preview.isNotBlank()) Text(memo.preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (lastPage?.let { it.page + 1 < it.totalPages } == true && !loading && error == null) item {
                TextButton(onClick = { page++ }, modifier = Modifier.fillMaxWidth()) { Text("더 보기") }
            }
        }
    }
}

@Composable
internal fun MemoColorChip(color: MemoColor, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val label = when (color) {
        MemoColor.LAVENDER -> "라벤더"
        MemoColor.MINT -> "민트"
        MemoColor.AMBER -> "노랑"
        MemoColor.ROSE -> "분홍"
    }
    FilterChip(selected, onClick, label = { Text(label) }, enabled = enabled, leadingIcon = { MemoColorDot(color) })
}

@Composable
private fun MemoColorDot(color: MemoColor) {
    val dark = LocalDarkTheme.current
    val tint = when (color) {
        MemoColor.LAVENDER -> if (dark) Color(0xFFC4B5FD) else Color(0xFF8058B7)
        MemoColor.MINT -> if (dark) Color(0xFF6EE7B7) else Color(0xFF18745D)
        MemoColor.AMBER -> if (dark) Color(0xFFFCD34D) else Color(0xFF995D0B)
        MemoColor.ROSE -> if (dark) Color(0xFFF9A8CA) else Color(0xFFBD4878)
    }
    Box(Modifier.size(10.dp).background(tint, CircleShape))
}
