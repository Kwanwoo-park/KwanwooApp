package com.kwanwoo.app.feature.member

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeatureItems
import com.kwanwoo.app.design.FeaturePagerState
import com.kwanwoo.app.feature.board.BoardCursor
import com.kwanwoo.app.feature.board.PostImage
import com.kwanwoo.app.feature.account.groupedDigits
import com.kwanwoo.app.ui.model.Post
import com.kwanwoo.app.ui.model.toUiPosts
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.flow.first

private const val PAGE_SIZE = 30
private const val COLUMNS = 3

internal class ProfilePosts(val email: String) {
    private var before: String? = null
    var pager by mutableStateOf(FeaturePagerState<Post>())
        private set
    var count by mutableStateOf<Long?>(null)
        private set

    suspend fun load(api: KwanwooApi, request: FeaturePagerState.Request, onUnauthorized: () -> Unit) {
        val current = pager
        var total: Long? = null
        var next: BoardCursor? = null
        val loaded = current.load(request, Post::id, onUnauthorized) { page ->
            val cursor = BoardCursor(page, before)
            val response = api.loadMemberPosts(email, page, PAGE_SIZE, cursor.before)
            total = response.totalCount
            next = cursor.next(response)
            FeatureItems(response.toUiPosts(), next?.page)
        }
        if (loaded && current === pager) {
            before = next?.before
            // Keyset pages omit the total. Keep the count from the first page, including local deletions.
            if (total != null) count = total
        }
    }

    fun refresh() {
        before = null
        pager = FeaturePagerState()
        count = null
    }

    fun remove(id: Long) {
        count = count?.let { (it - 1).coerceAtLeast(0) }
        // The sort key still works when its post was deleted. Only offset pages need to back up.
        if (before != null || (pager.request == null && pager.nextPage == null)) {
            pager.removeAll { it.id == id }
            return
        }
        // Deleting a post can move an unseen post onto the last loaded page.
        val remaining = pager.entries.filterNot { it.id == id }
        pager = FeaturePagerState(pager.listState, FeatureItems(remaining, remaining.size / PAGE_SIZE),
            loadImmediately = remaining.isEmpty())
    }
}

@Composable
internal fun ProfileGallery(
    gallery: ProfilePosts?,
    api: KwanwooApi,
    own: Boolean,
    modifier: Modifier,
    onOpenPost: (Long) -> Unit,
    onUnauthorized: () -> Unit,
    header: @Composable (ProfileInfo?) -> Unit,
) {
    val pager = gallery?.pager
    val scroll = pager?.listState ?: rememberLazyListState()
    var info by remember(gallery) { mutableStateOf<ProfileInfo?>(null) }
    var infoError by remember(gallery) { mutableStateOf<String?>(null) }
    var infoRetry by remember(gallery) { mutableIntStateOf(0) }
    LaunchedEffect(pager, own, infoRetry) {
        if (gallery == null) return@LaunchedEffect
        infoError = null
        try {
            info = api.loadProfileInfo(gallery.email, own)
        } catch (exception: Exception) {
            infoError = exception.requestError("프로필 정보를 불러오지 못했습니다", onUnauthorized)
            info = null
        }
    }
    val pending = pager?.request
    LaunchedEffect(pager, pending) {
        if (gallery != null && pending != null) gallery.load(api, pending, onUnauthorized)
    }
    val footer = pager?.nextPage?.let { "profile-page-$it" }
    LaunchedEffect(pager, footer) {
        if (pager != null && footer != null) {
            snapshotFlow { scroll.layoutInfo.visibleItemsInfo.any { it.key == footer } }.first { it }
            pager.loadMore()
        }
    }

    val posts = pager?.entries.orEmpty()
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 750.dp).fillMaxSize(),
            state = scroll, contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "profile-header") {
                Column {
                    header(info)
                    if (infoError != null) Box(Modifier.padding(horizontal = 16.dp)) {
                        FeatureError(infoError) { infoRetry++ }
                    }
                }
            }
            items((posts.size + COLUMNS - 1) / COLUMNS, key = { row -> posts[row * COLUMNS].id }) { row ->
                Row(Modifier.fillMaxWidth()) {
                    repeat(COLUMNS) { column ->
                        val post = posts.getOrNull(row * COLUMNS + column)
                        if (post == null) Spacer(Modifier.weight(1f))
                        else ProfileTile(api, post, Modifier.weight(1f), onOpenPost)
                    }
                }
            }
            if (pager != null) {
                when {
                    pager.error != null -> item { Box(Modifier.padding(16.dp)) { FeatureError(pager.error, pager::retry) } }
                    pager.loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    footer != null -> item(key = footer) { Spacer(Modifier.padding(1.dp)) }
                    posts.isEmpty() -> item { Text("표시할 게시글이 없습니다", Modifier.padding(20.dp)) }
                }
            }
        }
    }
}

@Composable
private fun ProfileTile(api: KwanwooApi, post: Post, modifier: Modifier, onOpenPost: (Long) -> Unit) {
    Box(
        modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surface)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            .clickable(role = Role.Button, onClickLabel = "게시글 보기") { onOpenPost(post.id) },
        contentAlignment = Alignment.Center,
    ) {
        val photo = post.images.firstOrNull()
        if (post.locked) {
            Column(Modifier.padding(8.dp)) {
                Text("유료 · ${post.price.groupedDigits()}원", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                Text(post.preview, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
        } else if (photo == null) Text("게시글 보기", style = MaterialTheme.typography.labelLarge)
        else PostImage(api, post.id, post.price > 0, photo, post.content.ifBlank { "게시글 사진" }, Modifier.fillMaxSize(), ContentScale.Inside)
    }
}
