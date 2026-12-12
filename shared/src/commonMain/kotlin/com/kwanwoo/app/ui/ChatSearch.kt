package com.kwanwoo.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.ApiException
import com.kwanwoo.app.data.ChatSearchHit
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.searchChat
import com.kwanwoo.app.data.serverLocalTime

internal class ChatSearchState {
    var query by mutableStateOf("")
    var from by mutableStateOf<String?>(null)
    var to by mutableStateOf<String?>(null)
    var periodExpanded by mutableStateOf(false)
    var results by mutableStateOf<List<ChatSearchHit>?>(null)
    var searchedTerm by mutableStateOf("")

    val periodLabel: String get() = when {
        from != null && to != null -> "$from ~ $to"
        from != null -> "${from}부터"
        to != null -> "${to}까지"
        else -> "전체 기간"
    }
}

private data class ChatSearchRequest(val term: String, val from: String?, val to: String?)
private enum class DateField { START, END }

@Composable
internal fun ChatSearchDialog(
    api: KwanwooApi, roomId: String, state: ChatSearchState, onUnauthorized: () -> Unit,
    onClose: () -> Unit, onOpen: (String) -> Unit,
) {
    var dateField by remember { mutableStateOf<DateField?>(null) }
    var request by remember { mutableStateOf<ChatSearchRequest?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val filters = ChatSearchRequest(state.query.trim(), state.from, state.to)
    fun submit() {
        if (filters.term.isEmpty() || request == filters) return
        focus.clearFocus()
        state.results = null
        error = null
        request = filters
    }
    LaunchedEffect(request) {
        val current = request ?: return@LaunchedEffect
        try {
            val hits = api.searchChat(roomId, current.term, current.from.orEmpty(), current.to.orEmpty())
            if (request == current) {
                state.results = hits
                state.searchedTerm = current.term
            }
        } catch (exception: Exception) {
            if (request == current) {
                error = if (exception is ApiException && exception.statusCode == 404) "이 채팅방에서는 대화 검색을 사용할 수 없습니다."
                    else exception.requestError("검색 결과를 불러오지 못했습니다.", onUnauthorized)
            }
        } finally {
            if (request == current) request = null
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("대화 검색") },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                FeatureField(state.query, { state.query = it }, "대화 내용 검색", 80,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }))
                TextButton(onClick = { state.periodExpanded = !state.periodExpanded }) {
                    Text("검색 기간 · ${state.periodLabel}")
                }
                if (state.periodExpanded) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { dateField = DateField.START }) { Text(state.from ?: "시작일") }
                        TextButton(onClick = { dateField = DateField.END }) { Text(state.to ?: "종료일") }
                    }
                    if (state.from != null || state.to != null) TextButton(onClick = { state.from = null; state.to = null }) {
                        Text("기간 초기화")
                    }
                }
                if (request != null) Text("검색 중입니다.")
                FeatureError(error)
                state.results?.let { hits ->
                    Text(if (hits.isEmpty()) "검색 결과가 없습니다." else "최근 검색 결과 ${hits.size}개")
                    val highlight = SpanStyle(
                        background = MaterialTheme.colorScheme.tertiaryContainer,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        fontWeight = FontWeight.Bold,
                    )
                    hits.forEach { hit ->
                        Column(Modifier.fillMaxWidth().clickable { onOpen(hit.id) }.padding(vertical = 8.dp)) {
                            if (serverLocalTime(hit.sentAt) != null) {
                                Text(hit.sentAt.replace('T', ' ').take(16), style = MaterialTheme.typography.labelSmall)
                            }
                            Text(highlightMatches(hit.text, state.searchedTerm, highlight))
                        }
                        HorizontalDivider()
                    }
                }
                PushOptionSwitch(api, "/api/mobile/push/rooms/$roomId/mute", "이 채팅방 푸시 음소거", onUnauthorized)
            }
        },
        confirmButton = {
            TextButton(enabled = filters.term.isNotEmpty() && filters != request, onClick = ::submit) { Text("검색") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("닫기") } },
    )
    dateField?.let { field ->
        val start = field == DateField.START
        TodoDatePicker(
            if (start) state.from else state.to, false, null, { dateField = null },
            clearLabel = if (start) "시작일 지우기" else "종료일 지우기",
            minDate = if (start) null else state.from,
            maxDate = if (start) state.to else null,
        ) { date ->
            if (start) state.from = date else state.to = date
            dateField = null
        }
    }
}

internal fun highlightMatches(text: String, term: String, style: SpanStyle) = buildAnnotatedString {
    append(text)
    if (term.isEmpty()) return@buildAnnotatedString
    var start = text.indexOf(term, ignoreCase = true)
    while (start >= 0) {
        val end = start + term.length
        addStyle(style, start, end)
        start = text.indexOf(term, startIndex = end, ignoreCase = true)
    }
}
