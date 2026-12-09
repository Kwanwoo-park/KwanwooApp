package com.kwanwoo.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.kwanwoo.app.ui.model.Screen
import com.kwanwoo.app.data.ThemeMode
import com.kwanwoo.app.data.profileImageUrl
import coil3.compose.AsyncImage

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
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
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
    color: Color = MaterialTheme.colorScheme.primary,
    imageUrl: String? = null,
) {
    val photo = imageUrl.orEmpty().profileImageUrl()
    var loaded by remember(photo) { mutableStateOf(false) }

    Box(
        modifier = modifier.clip(CircleShape).background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Text(
                text = name.take(1),
                color = Color.White,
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

private data class NavItem(val screen: Screen?, val label: String, val icon: ImageVector)

@Composable
fun BottomNavigation(
    current: Screen,
    unreadNotifications: Int,
    onNavigate: (Screen) -> Unit,
    onSettings: () -> Unit,
) {
    val items = listOf(
        NavItem(Screen.Feed, "홈", Icons.Outlined.Home),
        NavItem(Screen.Search, "검색", Icons.Outlined.Search),
        NavItem(Screen.Write, "작성", Icons.Outlined.AddAPhoto),
        NavItem(Screen.Chats, "채팅", Icons.Outlined.ChatBubbleOutline),
        NavItem(Screen.Notifications, "알림", Icons.Outlined.FavoriteBorder),
        NavItem(null, "설정", Icons.Outlined.Settings),
        NavItem(Screen.Profile, "프로필", Icons.Outlined.Person),
    )

    Box(
        modifier = Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            shape = RoundedCornerShape(999.dp),
            shadowElevation = 12.dp,
            tonalElevation = 3.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEach { item ->
                    val selected = item.screen == current || (current == Screen.ChatRoom && item.screen == Screen.Chats)
                    Box(contentAlignment = Alignment.TopEnd) {
                        IconButton(
                            onClick = { item.screen?.let(onNavigate) ?: onSettings() },
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                item.icon,
                                contentDescription = item.label,
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (item.screen == Screen.Notifications && unreadNotifications > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.error,
                                shape = CircleShape,
                                modifier = Modifier.size(17.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(if (unreadNotifications > 99) "99+" else unreadNotifications.toString(), color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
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
    onPassword: () -> Unit,
    onAdmin: (() -> Unit)?,
    onWithdrawal: () -> Unit,
    onDismiss: () -> Unit,
    onLogout: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 18.dp,
        ) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("개인 설정", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "닫기") }
                }
                HorizontalDivider()
                Column {
                    Text("화면 테마", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ThemeMode.entries.forEach { choice ->
                            FilterChip(themeMode == choice, { onThemeChange(choice) }, label = { Text(choice.label) })
                        }
                    }
                }
                SettingRow("프로필 공개", "공개를 끄면 팔로워만 볼 수 있습니다") {
                    Switch(checked = profilePublic == true, enabled = profilePublic != null && !savingVisibility, onCheckedChange = onVisibilityChange)
                }
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                audioSettings()
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable(enabled = profilePublic != null, onClick = onPassword),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                ) { Text("비밀번호 변경", modifier = Modifier.padding(14.dp), fontWeight = FontWeight.SemiBold) }
                if (onAdmin != null) Surface(
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onAdmin),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                ) { Text("서비스 관리", modifier = Modifier.padding(14.dp), fontWeight = FontWeight.SemiBold) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onLogout, enabled = !savingVisibility, modifier = Modifier.weight(1f)) { Text("로그아웃") }
                    Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("완료") }
                }
                Text(
                    "회원 탈퇴",
                    modifier = Modifier.align(Alignment.CenterHorizontally).clickable(enabled = profilePublic != null, onClick = onWithdrawal),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun SettingRow(title: String, description: String, action: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.size(12.dp))
        action()
    }
}
