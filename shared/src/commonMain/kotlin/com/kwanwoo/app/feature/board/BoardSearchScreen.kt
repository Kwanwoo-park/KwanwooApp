package com.kwanwoo.app.feature.board

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.MemberSearchHit
import com.kwanwoo.app.feature.hub.HubContents
import com.kwanwoo.app.feature.hub.HubItem
import com.kwanwoo.app.feature.hub.HubScope
import com.kwanwoo.app.feature.hub.SearchHistory
import com.kwanwoo.app.feature.hub.SearchSuggestions
import com.kwanwoo.app.feature.hub.publicPostSearch
import com.kwanwoo.app.feature.hub.recordSearch
import com.kwanwoo.app.feature.member.MemberSearchResults
import com.kwanwoo.app.feature.member.MemberSearchState
import com.kwanwoo.app.data.nextPageIndex
import com.kwanwoo.app.design.AppHeader
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeatureItems
import com.kwanwoo.app.design.FeaturePager
import com.kwanwoo.app.design.FeaturePagerState
import com.kwanwoo.app.ui.SystemBackHandler
import com.kwanwoo.app.ui.model.Post
import com.kwanwoo.app.ui.model.toUiPosts
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

@Composable
internal fun SearchScreen(
    contentPadding: PaddingValues,
    state: BoardSearchState,
    api: KwanwooApi,
    onFeed: () -> Unit,
    actions: BoardActions,
    onUnauthorized: () -> Unit,
    onMember: suspend (MemberSearchHit) -> Unit,
    openItem: suspend (HubItem) -> Unit,
) {
    val supported by api.serverFeatures.collectAsState()
    val scopes = HubScope.entries.filter { scope ->
        when (scope) {
            HubScope.BOARD, HubScope.MEMBER, HubScope.SAVED -> true
            HubScope.ALL -> MobileFeature.HUB.key in supported || MobileFeature.STUDIO.key in supported
            else -> MobileFeature.STUDIO.key in supported
        }
    }
    LaunchedEffect(scopes) {
        if (state.scope !in scopes) state.selectScope(HubScope.BOARD)
    }
    val focus = LocalFocusManager.current
    val requests = rememberCoroutineScope()
    var suggesting by remember(state, state.scope) { mutableStateOf(false) }
    fun submit() {
        focus.clearFocus()
        suggesting = false
        state.search()
        val submittedScope = state.scope
        val query = state.filters.query
        requests.launch { api.recordSearch(submittedScope, query, onUnauthorized) }
    }
    fun searchTerm(term: String) {
        suggesting = false
        focus.clearFocus()
        state.input = term
        state.selectScope(HubScope.BOARD)
    }
    SystemBackHandler {
        val page = state.matchPage
        when {
            page.group == null -> onFeed()
            page.index > 1 -> state.showMatches(page.group, page.index - 1)
            else -> state.showMatches()
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
        .padding(contentPadding).consumeWindowInsets(contentPadding).imePadding()) {
        AppHeader("통합 검색", trailing = {
            OutlinedButton(onClick = onFeed, shape = RoundedCornerShape(6.dp)) { Text("게시글 메인") }
        })
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.input,
                    onValueChange = {
                        if (it.length <= 255) {
                            state.input = it
                            suggesting = true
                        }
                    },
                    label = { Text(when (state.scope) {
                        HubScope.MEMBER -> "회원 닉네임"
                        HubScope.BOARD, HubScope.SAVED -> "본문·작성자·댓글·답글"
                        else -> "검색어"
                    }) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(6.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                )
                Button(onClick = ::submit, shape = RoundedCornerShape(6.dp)) { Text("검색") }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    scopes.forEach { option ->
                        FilterChip(state.scope == option, {
                            focus.clearFocus()
                            state.selectScope(option)
                        }, { Text(option.label) })
                    }
                }
                TextButton(onClick = { focus.clearFocus(); state.reset(scopes.first()) }) { Text("초기화") }
            }
            if (state.scope.publicPostSearch && suggesting) {
                SearchSuggestions(api, state.input, onUnauthorized) { term ->
                    state.input = term
                    submit()
                }
            }
        }
        HorizontalDivider()

        val filters = state.filters
        if (state.scope == HubScope.MEMBER) {
            MemberSearchResults(state.memberSearch, api, onUnauthorized, onMember)
        } else if (state.scope.publicPostSearch && !filters.active) {
            SearchHistory(api, onUnauthorized, ::searchTerm, actions.onOpen)
        } else if (!filters.active) {
            Text("검색어를 입력하거나 저장한 글을 선택해 주세요.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (state.scope != HubScope.BOARD && state.scope != HubScope.SAVED) {
            if (filters.query.length > 120) {
                Text("이 범위에서는 검색어를 120자 이내로 입력해 주세요.", Modifier.padding(16.dp))
            } else key(state.matchPage) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    HubContents(api, 0, onUnauthorized, openItem, filters.query, state.scope)
                }
            }
        } else if (!state.usePostList) {
            BoardMatchResults(state, api, actions.onOpen, onUnauthorized)
        } else {
            FeaturePager(state.pager, "일치하는 게시글이 없습니다", onUnauthorized, key = { it.id }, load = { page ->
                val result = try {
                    api.searchPosts(filters.query, filters.savedOnly, page)
                } catch (exception: ApiException) {
                    if (exception.statusCode == 404) throw ApiException("현재 서버에서는 게시글 검색을 사용할 수 없습니다.", 404)
                    throw exception
                }
                FeatureItems(result.toUiPosts(), nextPageIndex(page, result.nextCursor))
            }) { post ->
                BoardListPost(post, actions)
            }
        }
    }
}

@Composable
private fun BoardMatchResults(
    state: BoardSearchState, api: KwanwooApi, onOpen: (Long) -> Unit, onUnauthorized: () -> Unit,
) {
    val page = state.matchPage
    val filters = state.filters
    var error by remember(page) { mutableStateOf<String?>(null) }
    var attempt by remember(page) { mutableIntStateOf(0) }
    LaunchedEffect(api, page, attempt) {
        error = null
        try {
            val cards = api.loadBoardMatches(filters.query, filters.savedOnly, page.group, page.index)
            if (state.matchPage !== page) return@LaunchedEffect
            if (cards == null) state.usePostList = true else page.cards = cards
        } catch (exception: Exception) {
            error = exception.requestError("검색 결과를 불러오지 못했습니다", onUnauthorized)
        }
    }
    LazyColumn(
        state = page.listState, contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (page.group != null) item {
            TextButton(onClick = { state.showMatches() }) { Text("전체 검색 결과") }
        }
        val cards = page.cards
        if (error != null) item { FeatureError(error) { attempt++ } }
        else if (cards == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (cards.isEmpty()) item { Text("검색 결과가 없습니다.") }
        items(cards.orEmpty(), key = { it.group.name }) { card ->
            val title = if (filters.query.isEmpty()) "저장한 글" else card.group.label
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                card.hits.forEach { hit ->
                    Column(Modifier.fillMaxWidth().clickable { onOpen(hit.boardId) }.padding(vertical = 8.dp)) {
                        Text(hit.author, style = MaterialTheme.typography.labelLarge)
                        Text(hit.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    HorizontalDivider()
                }
                if (card.hasNext) TextButton(onClick = { state.showMatches(card.group, page.index + 1) }) {
                    Text("$title 더 보기")
                }
            }
        }
        if (page.group != null && page.index > 0) item {
            TextButton(onClick = { state.showMatches(page.group, page.index - 1) }) { Text("이전 결과") }
        }
    }
}

internal class BoardMatchPage(val group: BoardSearchGroup?, val index: Int) {
    val listState = LazyListState()
    var cards by mutableStateOf<List<BoardMatchCard>?>(null)
}

internal data class BoardSearchFilters(val query: String = "", val savedOnly: Boolean = false) {
    val active: Boolean get() = query.isNotEmpty() || savedOnly
}

internal class BoardSearchState {
    private var text by mutableStateOf("")
    var input: String
        get() = text
        set(value) {
            text = value
            if (scope == HubScope.MEMBER && memberSearch.keyword != value.trim()) {
                memberSearch = MemberSearchState(value.trim())
            }
        }
    var memberSearch by mutableStateOf(MemberSearchState(""))
        private set
    var scope by mutableStateOf(HubScope.ALL)
        private set
    var filters by mutableStateOf(BoardSearchFilters())
        private set
    var pager by mutableStateOf(FeaturePagerState<Post>(loadImmediately = false))
        private set
    var usePostList by mutableStateOf(false)
    var matchPage by mutableStateOf(BoardMatchPage(null, 0))
        private set

    fun showMatches(group: BoardSearchGroup? = null, page: Int = 0) {
        matchPage = BoardMatchPage(group, page)
    }

    fun selectScope(next: HubScope) {
        scope = next
        search()
    }

    fun search() {
        filters = BoardSearchFilters(input.trim(), scope == HubScope.SAVED)
        memberSearch = MemberSearchState(if (scope == HubScope.MEMBER) input.trim() else "")
        reload()
    }

    fun reset(initial: HubScope = HubScope.ALL) {
        input = ""
        selectScope(initial)
    }

    fun findPost(id: Long): Post? = pager.entries.firstOrNull { it.id == id }

    fun updatePost(id: Long, loadedPost: Post? = null, change: (Post) -> Post) {
        val previous = findPost(id) ?: loadedPost ?: return
        val updated = change(previous)
        val removedBookmark = filters.savedOnly && previous.bookmarked && !updated.bookmarked
        if (removedBookmark || previous.content != updated.content || previous.visibility != updated.visibility) {
            // Mutations can change membership and shift the server's offset-based pages.
            invalidatePost(id)
        } else {
            pager.updateFirst({ it.id == id }) { updated }
        }
    }

    fun invalidatePost(id: Long) {
        if (findPost(id) != null) {
            reload()
        } else if (matchPage.cards.orEmpty().any { card -> card.hits.any { it.boardId == id } }) {
            showMatches(matchPage.group, matchPage.index)
        }
    }

    private fun reload() {
        showMatches()
        usePostList = false
        pager = FeaturePagerState(loadImmediately = filters.active && (scope == HubScope.BOARD || scope == HubScope.SAVED))
    }
}
