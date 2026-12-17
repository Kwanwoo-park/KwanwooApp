package com.kwanwoo.app.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.network.profileImageUrl
import com.kwanwoo.app.data.ThemeMode
import com.kwanwoo.app.ui.model.Screen

@Composable
fun AppHeader(
    title: String,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke()
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun Avatar(
    name: String,
    modifier: Modifier = Modifier,
    imageUrl: String? = null,
) {
    val photo = imageUrl.orEmpty().profileImageUrl()
    var loaded by remember(photo) { mutableStateOf(false) }

    Box(
        modifier = modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Text(
                text = name.take(1),
                color = MaterialTheme.colorScheme.onPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
        }
        if (photo.isNotEmpty()) {
            AsyncImage(
                model = photo,
                contentDescription = if (loaded) "$name 프로필 사진" else null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                onLoading = { loaded = false },
                onSuccess = { loaded = true },
                onError = { loaded = false },
            )
        }
    }
}

private data class NavItem(
    val screen: Screen?,
    val label: String,
    val icon: ImageVector,
    val action: (() -> Unit)? = null,
)

@Composable
fun BottomNavigation(
    current: Screen,
    unreadNotifications: Int,
    onNavigate: (Screen) -> Unit,
    onSettings: () -> Unit,
    onRecommendation: (() -> Unit)?,
    profileName: String = "",
    profileUrl: String? = null,
) {
    val items = buildList {
        add(NavItem(Screen.Feed, "홈", Icons.Outlined.Home))
        add(NavItem(Screen.Search, "검색", Icons.Outlined.Search))
        add(NavItem(Screen.Write, "작성", Icons.Outlined.AddAPhoto))
        add(NavItem(Screen.Chats, "채팅", Icons.Outlined.ChatBubbleOutline))
        if (onRecommendation != null) {
            add(NavItem(null, "관리자의 추천", Icons.Outlined.PlayCircleOutline, onRecommendation))
        }
        add(NavItem(Screen.Notifications, "알림", Icons.Outlined.FavoriteBorder))
        add(NavItem(null, "설정", Icons.Outlined.Settings, onSettings))
        add(NavItem(Screen.Profile, "프로필", Icons.Outlined.Person))
    }

    Box(
        modifier = Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = if (onRecommendation == null) 380.dp else 428.dp).fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            shape = RoundedCornerShape(999.dp),
            shadowElevation = 12.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEach { item ->
                    val selected = item.screen == current || (current == Screen.ChatRoom && item.screen == Screen.Chats)
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        IconButton(
                            onClick = { item.screen?.let(onNavigate) ?: item.action?.invoke() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (item.screen == Screen.Profile && profileName.isNotBlank()) {
                                Avatar(profileName, Modifier.size(32.dp).semantics { contentDescription = item.label }, imageUrl = profileUrl)
                            } else {
                                Icon(
                                    item.icon,
                                    contentDescription = item.label,
                                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        if (item.screen == Screen.Notifications && unreadNotifications > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.error,
                                shape = CircleShape,
                                modifier = Modifier.align(Alignment.TopEnd).size(17.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(if (unreadNotifications > 99) "99+" else unreadNotifications.toString(), color = MaterialTheme.colorScheme.onError, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsDialog(
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
    profilePublic: Boolean?,
    savingVisibility: Boolean,
    errorMessage: String?,
    onVisibilityChange: (Boolean) -> Unit,
    audioSettings: @Composable () -> Unit,
    deviceSettings: @Composable () -> Unit,
    onMemos: () -> Unit,
    onBugReport: (() -> Unit)?,
    onPassword: () -> Unit,
    onAdmin: (() -> Unit)?,
    onWithdrawal: () -> Unit,
    onDismiss: () -> Unit,
    onLogout: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 18.dp,
        ) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("개인 설정", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "닫기") }
                }
                HorizontalDivider()
                SettingsLink("내 메모", onMemos)
                if (onBugReport != null) SettingsLink("버그 신고", onBugReport)
                if (onAdmin != null) SettingsLink("관리자 페이지", onAdmin)
                SettingsLink("비밀번호 변경", onPassword, enabled = profilePublic != null)
                HorizontalDivider()
                audioSettings()
                Column {
                    PreferenceSwitch("프로필 공개", profilePublic, !savingVisibility, "공개", "비공개", onVisibilityChange)
                    if (profilePublic == false) {
                        Text("팔로워만 볼 수 있습니다", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                Column {
                    Text("화면 테마", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ThemeMode.entries.forEach { choice ->
                            FilterChip(themeMode == choice, { onThemeChange(choice) }, label = { Text(choice.label) })
                        }
                    }
                }
                HorizontalDivider()
                deviceSettings()
                SettingsLink("로그아웃", onLogout, enabled = !savingVisibility)
                SettingsLink("회원 탈퇴", onWithdrawal, enabled = profilePublic != null, destructive = true)
            }
        }
    }
}

@Composable
private fun SettingsLink(title: String, onClick: () -> Unit, enabled: Boolean = true, destructive: Boolean = false) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(6.dp)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            Text(title, color = if (destructive && enabled) MaterialTheme.colorScheme.error else Color.Unspecified)
        }
    }
}
