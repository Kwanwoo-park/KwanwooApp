package com.kwanwoo.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.ui.model.Member
import com.kwanwoo.app.ui.model.Post
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

@Composable
fun MemberSearchScreen(
    contentPadding: PaddingValues,
    onSearch: suspend (String) -> List<Member>,
    onMemberClick: (Member) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var members by remember { mutableStateOf(emptyList<Member>()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query) {
        val keyword = query
        isLoading = false
        errorMessage = null
        if (keyword.isBlank()) {
            members = emptyList()
            return@LaunchedEffect
        }
        delay(350)
        isLoading = true
        try {
            val found = onSearch(keyword)
            currentCoroutineContext().ensureActive()
            members = found
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            currentCoroutineContext().ensureActive()
            errorMessage = exception.message ?: "회원 검색에 실패했습니다"
        }
        isLoading = false
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { AppHeader("Member Search", "닉네임에 검색어가 포함된 회원을 찾습니다.") }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("닉네임 검색") },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
            )
        }
        if (isLoading) item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        errorMessage?.let { message ->
            item { Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) }
        }
        items(members) { member ->
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onMemberClick(member) },
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(16.dp),
                tonalElevation = 2.dp,
            ) {
                Row(modifier = Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(member.name, Modifier.size(56.dp), Color(member.color), member.profileUrl)
                    Column(modifier = Modifier.padding(start = 13.dp).weight(1f)) {
                        Text(member.name, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun ProfileScreen(
    contentPadding: PaddingValues,
    name: String,
    email: String,
    profileUrl: String,
    onOpenPosts: (() -> Unit)?,
    onOpenFollowers: (() -> Unit)?,
    onOpenFollowing: (() -> Unit)?,
    onEditPhoto: (() -> Unit)?,
    menuActions: List<Pair<String, () -> Unit>>,
) {
    var menuOpen by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(contentPadding).background(MaterialTheme.colorScheme.surface),
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        item { AppHeader("내 프로필") }
        item {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val avatar = Modifier.size(128.dp)
                Avatar(name, if (onEditPhoto == null) avatar else avatar.clickable(onClickLabel = "프로필 사진 변경", onClick = onEditPhoto), imageUrl = profileUrl)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.Menu, "프로필 메뉴 열기") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            menuActions.forEach { (label, action) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = { menuOpen = false; action() })
                            }
                        }
                    }
                }
                if (email.isNotBlank()) Text(email, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            ) {
                if (onOpenPosts != null) TextButton(onClick = onOpenPosts) { Text("내 게시글") }
                if (onOpenFollowers != null) TextButton(onClick = onOpenFollowers) { Text("팔로워") }
                if (onOpenFollowing != null) TextButton(onClick = onOpenFollowing) { Text("팔로잉") }
            }
        }
    }
}

@Composable
fun MemberDetailScreen(
    memberName: String,
    profileUrl: String,
    posts: List<Post>,
    postCount: Long?,
    isLoading: Boolean,
    errorMessage: String?,
    onBack: () -> Unit,
    onOpenPost: (Long) -> Unit,
    onChat: (() -> Unit)?,
    isOpeningChat: Boolean,
    onLoadMore: (() -> Unit)?,
    listState: LazyListState = rememberLazyListState(),
    additionalActions: @Composable () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        state = listState,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            AppHeader(
                title = "회원 상세",
                leading = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
            )
        }
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Avatar(memberName, Modifier.size(96.dp), imageUrl = profileUrl)
                Text(memberName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                postCount?.let { Text("게시글 ${it}개", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (onChat != null) {
                    OutlinedButton(onClick = onChat, enabled = !isOpeningChat) {
                        Text(if (isOpeningChat) "채팅 여는 중…" else "1:1 채팅")
                    }
                }
                additionalActions()
            }
        }
        if (isLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (errorMessage != null) item {
            Column(Modifier.padding(20.dp)) {
                Text(errorMessage, color = MaterialTheme.colorScheme.error)
                if (onLoadMore != null) TextButton(onClick = onLoadMore, enabled = !isLoading) { Text("다시 시도") }
            }
        }
        if (!isLoading && errorMessage == null && posts.isEmpty()) item {
            Text("표시할 게시글이 없습니다", modifier = Modifier.padding(20.dp))
        }
        items(posts, key = { it.id }) { post ->
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onOpenPost(post.id) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                post.images.firstOrNull()?.let { image ->
                    PostImage(image, "게시글 사진", Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(post.content, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(post.date, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
        if (!isLoading && errorMessage == null && onLoadMore != null) item {
            TextButton(onClick = onLoadMore, modifier = Modifier.padding(horizontal = 16.dp)) { Text("이전 게시글 더 보기") }
        }
    }
}
