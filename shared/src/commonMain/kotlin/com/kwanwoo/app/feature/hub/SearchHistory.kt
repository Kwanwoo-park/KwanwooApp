package com.kwanwoo.app.feature.hub

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.ConfirmAction
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.ui.requestError
import io.ktor.client.call.body
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable

private const val HISTORY = "/api/activity/history"

@Serializable
internal data class ActivityPost(val boardId: Long, val author: String = "", val text: String = "")

@Serializable
internal data class Popular(val term: String, val yesterday: Int? = null) {
    fun label(rank: Int): String {
        val movement = when {
            yesterday == null -> " · 신규"
            yesterday > rank -> " · ↑${yesterday - rank}"
            yesterday < rank -> " · ↓${rank - yesterday}"
            else -> ""
        }
        return "$rank. $term$movement"
    }
}

@Serializable
internal data class SearchMemory(
    val available: Boolean,
    val enabled: Boolean,
    val searches: List<String> = emptyList(),
    val posts: List<ActivityPost> = emptyList(),
    val popular: List<Popular> = emptyList(),
)

internal enum class HistorySetting(val label: String, val explanation: String) {
    ENABLE("기록 저장 켜기", "이 계정으로 검색한 공개 게시글의 검색어와 최근 본 공개 무료 글을 저장합니다. 웹과 앱에서 함께 볼 수 있어요."),
    DISABLE("기록 저장 끄기", "웹과 앱의 기록 저장을 끄고 지금까지 저장한 검색어와 본 게시글 기록을 모두 삭제합니다."),
    CLEAR("기록 삭제", "검색어와 본 게시글 기록을 모두 삭제합니다. 이후의 기록은 계속 저장됩니다."),
}

internal suspend fun KwanwooApi.searchHistory(change: HistorySetting? = null): SearchMemory {
    val response = if (change == null) authorizedGet(HISTORY)
        else authorizedPost(HISTORY, mapOf("action" to change.name))
    val data = response.body<SearchMemory>()
    if (!data.available) throw ApiException("검색 기록을 사용할 수 없습니다. 잠시 후 다시 시도해 주세요.")
    return data
}

internal val HubScope.publicPostSearch: Boolean get() = this == HubScope.ALL || this == HubScope.BOARD

// Only count explicit public search submissions. Typing and private scopes never write history.
internal suspend fun KwanwooApi.recordSearch(scope: HubScope, query: String, expired: () -> Unit) {
    if (!scope.publicPostSearch || query.length !in 2..40 || !query.first().isLetter() ||
        !query.all { it.isLetterOrDigit() }) return
    try {
        authorizedPost(HISTORY, mapOf("action" to "SEARCH", "query" to query))
    } catch (e: Exception) {
        // History is optional and must not interrupt the search.
        e.requestError("검색 기록을 저장하지 못했습니다", expired)
    }
}

@Composable
internal fun SearchSuggestions(api: KwanwooApi, input: String, expired: () -> Unit, select: (String) -> Unit) {
    val query = input.trim()
    if (query.length !in 2..60) return
    var terms by remember(api, query) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(api, query) {
        delay(350)
        try {
            terms = api.authorizedGet("/api/activity/suggest", mapOf("query" to query)).body<List<String>>()
        } catch (e: Exception) {
            e.requestError("검색어를 추천할 수 없습니다", expired)
        }
    }
    if (terms.isNotEmpty()) TermRow(terms, select)
}

@Composable
private fun TermRow(terms: List<String>, select: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        terms.forEach { term -> SuggestionChip(onClick = { select(term) }, label = { Text(term) }) }
    }
}

@Composable
private fun ActivityPostRow(post: ActivityPost, open: () -> Unit) {
    TextButton(onClick = open, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Text(post.author, style = MaterialTheme.typography.labelLarge)
            Text(post.text.ifBlank { "사진 게시글" }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
internal fun SearchHistory(
    api: KwanwooApi,
    expired: () -> Unit,
    select: (String) -> Unit,
    openPost: (Long) -> Unit,
) {
    var history by remember(api) { mutableStateOf<SearchMemory?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var setting by remember { mutableStateOf<HistorySetting?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var unsupported by remember { mutableStateOf(false) }

    LaunchedEffect(api, attempt) {
        problem = null
        try {
            history = api.searchHistory()
        } catch (e: Exception) {
            if ((e as? ApiException)?.statusCode == 404) unsupported = true
            else problem = e.requestError("검색 기록을 불러오지 못했습니다", expired)
        }
    }

    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val data = history
        if (data == null) {
            item {
                when {
                    unsupported -> Text("검색어를 입력하거나 저장한 글을 선택해 주세요.")
                    problem != null -> FeatureError(problem) { attempt++ }
                    else -> LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            return@LazyColumn
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("검색·열람 기록 저장", style = MaterialTheme.typography.titleSmall)
                            Text("웹과 앱의 공개 게시글", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(data.enabled, onCheckedChange = {
                            setting = if (it) HistorySetting.ENABLE else HistorySetting.DISABLE
                        })
                    }
                    if (data.enabled) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton({ expanded = !expanded }) { Text(if (expanded) "기록 접기" else "기록 보기") }
                            TextButton({ setting = HistorySetting.CLEAR }) {
                                Text("기록 삭제")
                            }
                        }
                    }
                }
            }
        }
        if (data.enabled && expanded) {
            if (data.searches.isEmpty() && data.posts.isEmpty()) item { Text("저장된 기록이 없습니다.") }
            if (data.searches.isNotEmpty()) item {
                Text("최근 검색어", style = MaterialTheme.typography.titleMedium)
                TermRow(data.searches, select)
            }
            if (data.posts.isNotEmpty()) item { Text("최근 본 게시글", style = MaterialTheme.typography.titleMedium) }
            items(data.posts, key = { it.boardId }) { post ->
                ActivityPostRow(post) { openPost(post.boardId) }
            }
        }
        if (data.popular.isNotEmpty()) {
            item { Text("오늘 인기 검색어", style = MaterialTheme.typography.titleMedium) }
            items(data.popular.size) { i ->
                val term = data.popular[i]
                TextButton({ select(term.term) }, Modifier.fillMaxWidth()) {
                    Text(term.label(i + 1), Modifier.fillMaxWidth())
                }
            }
        }
    }

    setting?.let { change ->
        ConfirmAction(
            title = change.label,
            message = change.explanation,
            confirmLabel = change.label,
            onDismiss = { setting = null },
            onUnauthorized = expired,
            action = { history = api.searchHistory(change) },
            onSuccess = {
                expanded = change != HistorySetting.DISABLE
                setting = null
            },
        )
    }
}
