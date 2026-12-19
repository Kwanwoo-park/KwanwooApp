package com.kwanwoo.app.feature.member

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kwanwoo.app.design.PreferenceSwitch
import com.kwanwoo.app.deviceInfo
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeatureField
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

@Composable
internal fun BugReportScreen(api: KwanwooApi, onBack: () -> Unit, onUnauthorized: () -> Unit, origin: String = "") {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var screen by remember { mutableStateOf("") }
    var attach by remember { mutableStateOf(false) }
    val failure = remember { api.recentFailure }
    fun makeDiagnostic(recent: Boolean) = listOfNotNull(deviceInfo, origin, failure?.takeIf { recent }?.description)
        .filter { it.isNotBlank() }.joinToString(" · ")
    val diagnostic = makeDiagnostic(failure?.isRecent() == true)
    val extra = if (attach) "\n\n[진단] $diagnostic" else ""
    var description by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (sending || sent) return
        sending = true
        error = null
        scope.launch {
            try {
                val recent = failure?.takeIf { attach && it.isRecent() }
                val details = if (attach) description + "\n\n[진단] " + makeDiagnostic(recent != null) else description
                api.sendBugReport(title, screen.ifBlank { if (attach) origin else "" }, details, recent?.traceId)
                title = ""
                screen = ""
                description = ""
                sent = true
            } catch (exception: Exception) {
                error = exception.requestError("신고를 접수하지 못했습니다. 잠시 후 다시 시도해 주세요.", onUnauthorized)
            } finally {
                sending = false
            }
        }
    }

    FeaturePage("버그 신고", onBack) {
        FeatureForm {
            if (sent) {
                Text("버그 신고가 접수되었습니다.", style = MaterialTheme.typography.titleMedium)
                Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("확인") }
                TextButton(onClick = { sent = false }) { Text("다른 버그 신고") }
                return@FeatureForm
            }
            Text("접수된 내용은 관리자만 확인할 수 있습니다.")
            FeatureField(title, { title = it }, "제목", 100, !sending)
            FeatureField(screen, { screen = it }, "발생 화면 (선택)", 100, !sending)
            Text("어떤 순서로 무엇을 했을 때 문제가 발생했나요?", style = MaterialTheme.typography.bodyMedium)
            FeatureField(description, { description = it }, "상세 내용 (${description.length} / 2,000)", 2000, !sending, multiline = true)
            Text("비밀번호, 인증번호 등 민감한 정보는 입력하지 마세요.", style = MaterialTheme.typography.bodySmall)
            PreferenceSwitch("앱·기기 및 최근 오류 정보 첨부", attach, !sending) { attach = it }
            if (attach) Text(diagnostic, style = MaterialTheme.typography.bodySmall)
            if (description.length + extra.length > 2000) Text("진단 정보를 포함해 2,000자까지 보낼 수 있습니다.")
            FeatureError(error)
            Button(
                onClick = ::submit,
                enabled = !sending && description.length + extra.length <= 2000 && title.isNotBlank() && description.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (sending) "보내는 중…" else "신고 보내기") }
        }
    }
}
