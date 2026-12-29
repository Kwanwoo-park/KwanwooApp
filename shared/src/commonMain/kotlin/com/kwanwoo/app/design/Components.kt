package com.kwanwoo.app.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.kwanwoo.app.core.network.profileImageUrl
import com.kwanwoo.app.data.ThemeMode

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
internal fun BackHeader(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    backEnabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    AppHeader(title, subtitle, leading = { AppBackButton(onBack, enabled = backEnabled) }, trailing = trailing)
}

@Composable
internal fun AppBackButton(
    onBack: () -> Unit,
    enabled: Boolean = true,
    contentDescription: String = "뒤로",
) {
    IconButton(enabled = enabled, onClick = onBack) {
        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription)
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
    onSupport: () -> Unit,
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
                SettingsLink("고객센터", onSupport)
                if (onAdmin != null) SettingsLink("관리자", onAdmin)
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
