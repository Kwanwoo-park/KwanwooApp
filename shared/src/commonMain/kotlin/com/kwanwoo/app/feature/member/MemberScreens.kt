package com.kwanwoo.app.feature.member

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.design.AppHeader
import com.kwanwoo.app.design.Avatar
import com.kwanwoo.app.design.StudyBlue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

@Composable
fun MemberSearchScreen(
    contentPadding: PaddingValues,
    onSearch: suspend (String) -> List<RemoteMember>,
    onMemberClick: (RemoteMember) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var members by remember { mutableStateOf(emptyList<RemoteMember>()) }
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
                    Avatar(member.name, Modifier.size(56.dp), StudyBlue, member.profile)
                    Column(modifier = Modifier.padding(start = 13.dp).weight(1f)) {
                        Text(member.name, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProfileScreen(
    contentPadding: PaddingValues,
    api: KwanwooApi,
    gallery: ProfilePosts?,
    onOpenPost: (Long) -> Unit,
    onUnauthorized: () -> Unit,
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
    ProfileGallery(
        gallery = gallery, api = api, own = true, onOpenPost = onOpenPost, onUnauthorized = onUnauthorized,
        modifier = Modifier.fillMaxSize().padding(contentPadding).background(MaterialTheme.colorScheme.surface),
    ) { info ->
        Column {
            AppHeader("내 프로필")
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
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            ) {
                if (onOpenPosts != null) TextButton(onClick = onOpenPosts) {
                    Text(gallery?.count?.let { "내 게시글 ${it}개" } ?: "내 게시글")
                }
                if (onOpenFollowers != null) TextButton(onClick = onOpenFollowers) {
                    Text(info?.let { "팔로워 ${it.followers}명" } ?: "팔로워")
                }
                if (onOpenFollowing != null) TextButton(onClick = onOpenFollowing) {
                    Text(info?.let { "팔로잉 ${it.following}명" } ?: "팔로잉")
                }
            }
        }
    }
}

@Composable
internal fun MemberDetailScreen(
    api: KwanwooApi,
    gallery: ProfilePosts,
    own: Boolean,
    onUnauthorized: () -> Unit,
    memberName: String,
    profileUrl: String,
    onBack: () -> Unit,
    onOpenPost: (Long) -> Unit,
    onChat: (() -> Unit)?,
    isOpeningChat: Boolean,
    additionalActions: @Composable (ProfileInfo?) -> Unit,
) {
    ProfileGallery(
        gallery = gallery, api = api, own = own, onOpenPost = onOpenPost, onUnauthorized = onUnauthorized,
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
    ) { info ->
        Column {
            AppHeader(
                title = "회원 상세",
                leading = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
            )
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Avatar(memberName, Modifier.size(96.dp), imageUrl = profileUrl)
                Text(memberName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                gallery.count?.let { Text("게시글 ${it}개", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (onChat != null) {
                    OutlinedButton(onClick = onChat, enabled = !isOpeningChat) {
                        Text(if (isOpeningChat) "채팅 여는 중…" else "1:1 채팅")
                    }
                }
                additionalActions(info)
            }
        }
    }
}
