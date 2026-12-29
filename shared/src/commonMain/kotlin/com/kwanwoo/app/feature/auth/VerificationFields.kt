package com.kwanwoo.app.feature.auth

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.kwanwoo.app.design.FeatureField

@Composable
internal fun PasswordField(value: String, label: String, enabled: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}

@Composable
internal fun SendCodeButton(cooldown: VerificationWindow?, enabled: Boolean, onSend: () -> Unit) {
    val seconds = countdownSeconds(cooldown)
    TextButton(enabled = enabled && seconds == 0L, onClick = onSend) {
        Text(if (seconds > 0) "${seconds}초 후 다시 받기" else "인증번호 보내기")
    }
}

@Composable
internal fun EmailCodeField(
    window: VerificationWindow?,
    code: String,
    onChange: (String) -> Unit,
    enabled: Boolean,
    confirmLabel: String,
    validEmail: Boolean = true,
    onConfirm: () -> Unit,
) {
    if (window == null) return
    val seconds = countdownSeconds(window)
    val active = enabled && seconds > 0
    Text(if (seconds > 0) "남은 시간 ${verificationTime(seconds)}" else "인증번호가 만료되었습니다")
    FeatureField(
        code, { onChange(it.filter { digit -> digit in '0'..'9' }) }, "인증번호 6자리", 6, active,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    TextButton(enabled = active && validEmail && code.length == 6, onClick = onConfirm) { Text(confirmLabel) }
}
