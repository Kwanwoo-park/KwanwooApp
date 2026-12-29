package com.kwanwoo.app.feature.auth

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.generated.resources.Res
import com.kwanwoo.app.LocalDesktop
import com.kwanwoo.app.ui.desktopSubmit
import com.kwanwoo.app.generated.resources.login_background
import com.kwanwoo.app.ui.SystemBackHandler
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun LoginScreen(
    isLoading: Boolean,
    errorMessage: String?,
    waitFor: (String) -> VerificationWindow?,
    onWaitExpired: () -> Unit,
    onEmailChange: () -> Unit,
    rooftopLogin: Boolean,
    onRooftopLogin: (Boolean) -> Unit,
    onLogin: (String, String) -> Unit,
    onOAuthLogin: (String) -> Unit,
    onRegister: () -> Unit,
    onRecoverAccount: () -> Unit,
    onAppeal: () -> Unit,
    onDemo: () -> Unit,
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val desktop = LocalDesktop.current
    val window = waitFor(email)
    val remaining = countdownSeconds(window)
    LaunchedEffect(window, remaining == 0L) {
        if (window != null && remaining == 0L) onWaitExpired()
    }
    val canLogin = !isLoading && remaining == 0L && email.isNotBlank() && password.isNotBlank()
    if (rooftopLogin) {
        LaunchedEffect(Unit) { scroll.scrollTo(0) }
        SystemBackHandler { onRooftopLogin(false) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Image(
            painter = painterResource(Res.drawable.login_background),
            contentDescription = null,
            modifier = Modifier.fillMaxSize().alpha(0.34f),
            contentScale = ContentScale.Crop,
        )
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f)))
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp).verticalScroll(scroll),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                modifier = (if (desktop) Modifier.widthIn(max = 460.dp) else Modifier).fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                shadowElevation = 18.dp,
            ) {
                Column(modifier = Modifier.padding(26.dp), verticalArrangement = Arrangement.spacedBy(if (desktop) 8.dp else 16.dp)) {
                    Text("Kwanwoo APP", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                    if (rooftopLogin) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("로그인 후 옥상 놀이터에 입장합니다", Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
                            TextButton(onClick = { onRooftopLogin(false) }, enabled = !isLoading) { Text("취소") }
                        }
                    } else {
                        Text("사진과 일상을 나누는 공간", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it; onEmailChange() },
                        label = { Text("이메일") },
                        placeholder = { Text("name@example.com") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("비밀번호") },
                        modifier = Modifier.fillMaxWidth().desktopSubmit(canLogin) { onLogin(email, password) },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, "비밀번호 표시")
                            }
                        },
                    )
                    val notice = if (remaining > 0) "로그인 요청 한도를 초과했습니다." else errorMessage
                    if (notice != null) {
                        Text(notice, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = { onLogin(email, password) },
                        enabled = canLogin,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        if (isLoading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        else if (remaining > 0) Text("${verificationTime(remaining)} 후 다시 시도")
                        else Text(if (rooftopLogin) "로그인하고 입장" else "로그인")
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = onRecoverAccount, enabled = !isLoading) { Text("아이디/비밀번호 찾기") }
                        TextButton(onClick = onRegister, enabled = !isLoading) { Text("회원가입") }
                    }
                    HorizontalDivider()
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { onOAuthLogin("google") },
                            enabled = !isLoading,
                            modifier = Modifier.weight(1f),
                        ) { Text("Google") }
                        FilledTonalButton(
                            onClick = { onOAuthLogin("naver") },
                            enabled = !isLoading,
                            modifier = Modifier.weight(1f),
                        ) { Text("Naver") }
                    }
                    TextButton(onClick = onAppeal, enabled = !isLoading) { Text("계정 차단 이의제기") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onDemo, enabled = !isLoading, modifier = Modifier.weight(1f)) { Text("가입 없이 체험") }
                        TextButton(
                            onClick = { onRooftopLogin(true) },
                            enabled = !isLoading && !rooftopLogin,
                            modifier = Modifier.weight(1f),
                        ) { Text("옥상 놀이터") }
                    }
                }
            }
        }
    }
}
