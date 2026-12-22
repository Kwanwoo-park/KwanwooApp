package com.kwanwoo.app.feature.board

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.design.Avatar
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.feature.member.FollowListEntry
import com.kwanwoo.app.feature.member.FollowToggle
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteBottomSheet(
    postId: Long,
    listState: LazyListState,
    viewerEmail: String?,
    api: KwanwooApi,
    onDismiss: () -> Unit,
    onMemberClick: (RemoteMember) -> Unit,
    onFollowChanged: (String) -> Unit,
    onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var members by remember(postId) { mutableStateOf<List<FollowListEntry>>(emptyList()) }
    var isLoading by remember(postId) { mutableStateOf(true) }
    var errorMessage by remember(postId) { mutableStateOf<String?>(null) }
    var retry by remember(postId) { mutableIntStateOf(0) }
    LaunchedEffect(api, postId, retry) {
        isLoading = true
        errorMessage = null
        try {
            val result = api.loadFavorites(postId)
            members = result.list.map { favorite ->
                FollowListEntry(favorite.member, result.following[favorite.id.toString()] == true, favorite.emoji)
            }
        } catch (exception: Exception) {
            errorMessage = exception.requestError("반응 목록을 불러오지 못했습니다", onUnauthorized)
        } finally {
            isLoading = false
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.65f)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("반응", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "반응 닫기") }
            }
            HorizontalDivider()
            when {
                isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                errorMessage != null -> Box(
                    Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) { Column(horizontalAlignment = Alignment.CenterHorizontally) { FeatureError(errorMessage) { retry++ } } }
                members.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("아직 반응을 남긴 회원이 없습니다", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyColumn(state = listState, contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(members, key = { it.member.email }) { favorite ->
                        val member = favorite.member
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                Modifier.weight(1f).clickable(
                                    enabled = member.email.isNotBlank(),
                                    onClickLabel = "프로필 열기",
                                    role = Role.Button,
                                    onClick = { onMemberClick(member) },
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Avatar(member.name, Modifier.size(46.dp), imageUrl = member.profile)
                                Text("${favorite.emoji} ${member.name}", fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
                            }
                            if (member.email.isNotBlank() && member.email != viewerEmail) {
                                FollowToggle(favorite) {
                                    scope.launch { favorite.toggle(api, onUnauthorized, onFollowChanged) }
                                }
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(start = 76.dp))
                    }
                }
            }
        }
    }
}
