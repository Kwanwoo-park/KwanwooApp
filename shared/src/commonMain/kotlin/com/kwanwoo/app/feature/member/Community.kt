package com.kwanwoo.app.feature.member

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.core.network.absoluteServerUrl
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.nextPageIndex
import com.kwanwoo.app.design.Avatar
import com.kwanwoo.app.design.ConfirmAction
import com.kwanwoo.app.design.FeatureChoice
import com.kwanwoo.app.design.FeatureError
import com.kwanwoo.app.design.FeatureField
import com.kwanwoo.app.design.FeatureForm
import com.kwanwoo.app.design.FeatureItems
import com.kwanwoo.app.design.FeaturePage
import com.kwanwoo.app.design.FeaturePager
import com.kwanwoo.app.design.FeaturePagerState
import com.kwanwoo.app.feature.auth.VerificationWindow
import com.kwanwoo.app.feature.auth.countdownSeconds
import com.kwanwoo.app.feature.auth.rememberVerificationSteps
import com.kwanwoo.app.feature.auth.verificationTime
import com.kwanwoo.app.ui.requestError
import kotlinx.coroutines.launch

internal class FollowListEntry(val member: RemoteMember, following: Boolean, val emoji: String = "") {
    var following by mutableStateOf(following)
        private set
    var working by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    suspend fun toggle(api: KwanwooApi, onUnauthorized: () -> Unit, onChanged: (String) -> Unit) {
        if (working) return
        working = true
        error = null
        try {
            following = api.setFollowing(member.email, !following)
            onChanged(member.email)
        } catch (exception: Exception) {
            error = exception.requestError("팔로우 상태를 변경하지 못했습니다", onUnauthorized)
        } finally {
            working = false
        }
    }
}

@Composable
internal fun FollowScreen(
    api: KwanwooApi, member: RemoteMember, viewer: String, initialType: FollowListType,
    onBack: () -> Unit, onMember: (RemoteMember) -> Unit, onFollowChanged: (String) -> Unit, onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var type by remember(member.email, initialType) { mutableStateOf(initialType) }
    var count by remember(member.email, type) { mutableStateOf<Long?>(null) }
    FeaturePage(type.label, onBack, subtitle = member.name) {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FollowListType.entries.forEach { item ->
                FilterChip(type == item, { type = item }, label = {
                    Text(item.label + if (type == item && count != null) " $count" else "")
                })
            }
        }
        FeaturePager(remember(member.email, type) { FeaturePagerState() }, "표시할 회원이 없습니다", onUnauthorized, key = { it.member.email }, load = { page ->
            val result = api.loadFollowing(member.email, type, page)
            count = result.totalCount
            val records = if (type == FollowListType.FOLLOWERS) result.follower else result.following
            FeatureItems(records.map {
                FollowListEntry(if (type == FollowListType.FOLLOWERS) it.follower else it.following, result.follow[it.id.toString()] == true)
            }, nextPageIndex(page, result.nextCursor))
        }) { entry ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f).clickable { onMember(entry.member) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Avatar(entry.member.name, Modifier.size(44.dp), imageUrl = entry.member.profile.absoluteServerUrl())
                    Text(entry.member.name, style = MaterialTheme.typography.titleSmall)
                }
                if (entry.member.email != viewer) FollowToggle(entry) {
                    scope.launch { entry.toggle(api, onUnauthorized, onFollowChanged) }
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
internal fun FollowProfileActions(
    api: KwanwooApi, viewerEmail: String, profile: RemoteMember, onList: (FollowListType) -> Unit,
    info: ProfileInfo?, onFollowChanged: (String) -> Unit, onReport: (() -> Unit)?, onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var relation by remember(viewerEmail, profile.email) { mutableStateOf<FollowListEntry?>(null) }
    var error by remember(viewerEmail, profile.email) { mutableStateOf<String?>(null) }
    var retry by remember(viewerEmail, profile.email) { mutableIntStateOf(0) }
    val otherMember = viewerEmail.isNotBlank() && profile.email != viewerEmail
    LaunchedEffect(viewerEmail, profile.email, retry) {
        if (!otherMember) return@LaunchedEffect
        error = null
        try {
            relation = FollowListEntry(profile, api.followsMember(viewerEmail, profile.email))
        } catch (exception: Exception) {
            error = exception.requestError("팔로우 상태를 불러오지 못했습니다", onUnauthorized)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FollowListType.entries.forEach { type ->
            val count = if (type == FollowListType.FOLLOWERS) info?.followers else info?.following
            TextButton(onClick = { onList(type) }) { Text(count?.let { "${type.label} ${it}명" } ?: type.label) }
        }
    }
    if (otherMember) {
        relation?.let { entry ->
            FollowToggle(entry) { scope.launch { entry.toggle(api, onUnauthorized, onFollowChanged) } }
        }
        FeatureError(error) { retry++ }
        if (onReport != null) TextButton(onClick = onReport) { Text("회원 신고") }
    }
}

@Composable
internal fun FollowToggle(entry: FollowListEntry, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.End) {
        OutlinedButton(enabled = !entry.working, onClick = onClick) {
            Text(if (entry.following) "팔로우 취소" else "팔로우")
        }
        FeatureError(entry.error)
    }
}

@Composable
internal fun ReportDialog(api: KwanwooApi, target: ReportTarget, onDismiss: () -> Unit, onSent: () -> Unit, onUnauthorized: () -> Unit) {
    val scope = rememberCoroutineScope()
    var reason by remember(target) { mutableStateOf<ReportReason?>(null) }
    var detail by remember(target) { mutableStateOf("") }
    var description by remember(target) { mutableStateOf("") }
    var snapshot by remember(target) { mutableStateOf(target.preview.take(2000)) }
    var busy by remember(target) { mutableStateOf(false) }
    var error by remember(target) { mutableStateOf<String?>(null) }
    val wordRequest = target.type == ReportTargetType.FORBIDDEN_WORD
    var word by remember(target) { mutableStateOf("") }
    val selected = reason
    val valid = (!wordRequest || validRequestedWord(word)) && selected != null && description.isNotBlank() && (selected != ReportReason.ETC || detail.isNotBlank())
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (wordRequest) target.type.label else "${target.type.label} 신고") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (wordRequest) {
                    FeatureField(word, { word = it }, "신청 단어 · 100자 이내", 100, !busy)
                    if (word.isNotEmpty() && !validRequestedWord(word)) FeatureError("공백만 있거나 제어 문자가 포함된 단어는 신청할 수 없습니다.")
                }
                FeatureChoice(selected?.label ?: "신고 사유 선택", ReportReason.entries, { it.label }, !busy) { reason = it }
                if (selected == ReportReason.ETC) FeatureField(detail, { detail = it }, "기타 사유", 200, !busy)
                FeatureField(description, { description = it }, "상세 내용", 1000, !busy, multiline = true)
                FeatureField(snapshot, { snapshot = it }, "참고 내용 (선택)", 2000, !busy, multiline = true)
                FeatureError(error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && valid, onClick = {
                if (!busy && selected != null && valid) scope.launch {
                    busy = true
                    error = null
                    try {
                        api.createReport(ReportDraft(
                            target.type, if (wordRequest) word.trim() else target.id, selected,
                            detail.trim().takeIf { selected == ReportReason.ETC },
                            description.trim(), snapshot.trim().takeIf { it.isNotEmpty() },
                        ))
                        onSent()
                    } catch (exception: Exception) {
                        error = exception.requestError("신고를 제출하지 못했습니다", onUnauthorized)
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) "제출 중…" else if (wordRequest) "금칙어 신청" else "신고 제출") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
internal fun ReportsScreen(api: KwanwooApi, onBack: () -> Unit, onUnauthorized: () -> Unit, requestWord: Boolean = false) {
    var applying by remember { mutableStateOf(requestWord) }
    var revision by remember { mutableIntStateOf(0) }
    var cancel by remember { mutableStateOf<RemoteReport?>(null) }
    FeaturePage("내 신고", onBack, trailing = {
        TextButton(onClick = { applying = true }) { Text("금칙어 신청") }
    }) {
        FeaturePager(remember(revision) { FeaturePagerState() }, "제출한 신고가 없습니다", onUnauthorized, key = { it.id }, load = { page ->
            val response = api.loadReports(page)
            FeatureItems(response.list, (response.page + 1).takeIf { it < response.totalPages })
        }) { report ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${report.targetType.label} · ${report.reason.label}", style = MaterialTheme.typography.titleMedium)
                Text("${reportStatus(report.status)} · ${report.registerTime.take(10)}", style = MaterialTheme.typography.labelMedium)
                if (report.targetId.isNotBlank()) {
                    val label = if (report.targetType == ReportTargetType.FORBIDDEN_WORD) "신청 단어" else "대상"
                    Text("$label ${report.targetId}", style = MaterialTheme.typography.bodySmall)
                }
                Text(report.description)
                report.reasonDetail?.takeIf { it.isNotBlank() }?.let { Text(it) }
                report.snapshot?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                report.action?.let { Text("처리 결과 · ${sanctionLabel(it)}", style = MaterialTheme.typography.bodyMedium) }
                report.reportMemo?.takeIf { it.isNotBlank() }?.let { Text("처리 메모 $it") }
                if (report.status == "PENDING") TextButton(onClick = { cancel = report }) { Text("신고 취소") }
                HorizontalDivider()
            }
        }
    }
    if (applying) ReportDialog(api, ReportTarget(ReportTargetType.FORBIDDEN_WORD, "", ""),
        onDismiss = { applying = false }, onSent = { applying = false; revision++ }, onUnauthorized = onUnauthorized)
    cancel?.let { report ->
        ConfirmAction(
            "신고를 취소할까요?", confirmLabel = "신고 취소", onDismiss = { cancel = null },
            onUnauthorized = onUnauthorized, action = { api.cancelReport(report.id) }, onSuccess = { cancel = null; revision++ },
        )
    }
}

@Composable
internal fun AppealHistoryScreen(api: KwanwooApi, onBack: () -> Unit, onUnauthorized: () -> Unit) {
    var context by remember(api) { mutableStateOf<AppealContext?>(null) }
    var error by remember(api) { mutableStateOf<String?>(null) }
    var retry by remember(api) { mutableIntStateOf(0) }
    LaunchedEffect(api, retry) {
        error = null
        try {
            context = api.loadAppealContext()
        } catch (exception: Exception) {
            error = exception.requestError("신고·제재 내역을 불러오지 못했습니다", onUnauthorized)
        }
    }

    FeaturePage("제재·이의제기 내역", onBack) {
        FeatureForm {
            Text("계정 차단에 대한 이의제기는 로그인 화면에서 이메일을 인증한 뒤 제출할 수 있습니다.")
            if (context == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            FeatureError(error) { retry++ }

            context?.let { info ->
                Text("적용된 제재", style = MaterialTheme.typography.titleMedium)
                if (info.sanctions.isEmpty()) Text("적용된 제재가 없습니다")
                info.sanctions.forEach { sanction ->
                    Text(listOfNotNull(sanction.targetType?.label, sanctionLabel(sanction.sanctionType)).joinToString(" · "))
                    sanction.reportReason?.let { Text("신고 사유 · ${it.label}", style = MaterialTheme.typography.bodySmall) }
                    sanction.sanctionReason?.let { Text("제재 사유 · $it", style = MaterialTheme.typography.bodySmall) }
                    sanction.reportDescription?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text("적용 ${sanction.startedAt.replace('T', ' ').take(16)}", style = MaterialTheme.typography.bodySmall)
                    sanction.expiredAt?.let { Text("만료 ${it.replace('T', ' ').take(16)}", style = MaterialTheme.typography.bodySmall) }
                    HorizontalDivider()
                }
                AppealHistory(info.appeals)
            }
        }
    }
}

@Composable
private fun AppealHistory(appeals: List<RemoteAppeal>) {
    Text("내 상소 내역", style = MaterialTheme.typography.titleMedium)
    if (appeals.isEmpty()) Text("제출한 상소문이 없습니다")
    appeals.forEach { appeal ->
        Text(appeal.title, style = MaterialTheme.typography.titleSmall)
        val status = when (appeal.status) {
            "ACCEPTED" -> "승인"
            "REJECTED" -> "반려"
            else -> reportStatus(appeal.status)
        }
        Text("$status · ${appeal.registerTime.replace('T', ' ').take(16)}", style = MaterialTheme.typography.labelMedium)
        Text(appeal.content)
        HorizontalDivider()
    }
}

@Composable
internal fun GuestAppealScreen(api: KwanwooApi, onBack: () -> Unit) {
    val steps = rememberVerificationSteps()
    val guest = remember(api) { GuestAppeal(api) }
    var history by remember(api) { mutableStateOf<List<RemoteAppeal>?>(null) }
    var email by remember { mutableStateOf("") }
    var codeWindow by remember { mutableStateOf<VerificationWindow?>(null) }
    var resendWindow by remember { mutableStateOf<VerificationWindow?>(null) }
    var code by remember { mutableStateOf("") }
    var token by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }

    fun clearVerification() {
        token = null
        code = ""
        codeWindow = null
    }

    val normalizedEmail = email.trim()
    val validEmail = isValidAppealEmail(normalizedEmail)
    val proof = token
    val codeSeconds = countdownSeconds(codeWindow)
    val resendSeconds = countdownSeconds(resendWindow)
    FeaturePage("계정 차단 이의제기", { if (!steps.busy) onBack() }) {
        FeatureForm {
            Text("차단된 계정의 가입 이메일을 인증하면 내 상소 내역을 확인하거나 새 이의제기를 제출할 수 있습니다.")
            FeatureField(email, { next ->
                if (next.trim() != normalizedEmail) {
                    clearVerification()
                    history = null
                    steps.notice = null
                    steps.error = null
                }
                email = next
            }, "가입 이메일", 254, !steps.busy && proof == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            if (proof == null) {
                Text(
                    "인증번호는 5분간 유효합니다. 5회 틀리면 5분간 인증이 제한되며, 반복하면 15분, 최대 60분까지 늘어납니다.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (normalizedEmail.isNotEmpty() && !validEmail) FeatureError("이메일 형식을 확인해 주세요")
                TextButton(enabled = !steps.busy && validEmail && resendSeconds == 0L, onClick = {
                    steps.submit("인증번호를 보내지 못했습니다") {
                        val result = guest.sendCode(normalizedEmail)
                        code = ""
                        codeWindow = VerificationWindow(result.expiresInSeconds)
                        resendWindow = VerificationWindow(60)
                        steps.notice = result.message ?: "차단된 계정의 이메일이라면 인증번호가 발송됩니다"
                    }
                }) { Text(if (resendSeconds > 0) "${resendSeconds}초 후 다시 받기" else "인증번호 보내기") }
                if (codeWindow != null) {
                    Text(if (codeSeconds > 0) "남은 시간 ${verificationTime(codeSeconds)}" else "인증번호가 만료되었습니다")
                    FeatureField(code, { code = it.filter { character -> character in '0'..'9' } }, "인증번호 6자리", 6,
                        !steps.busy && codeSeconds > 0, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    TextButton(enabled = !steps.busy && validEmail && codeSeconds > 0 && code.length == 6, onClick = {
                        steps.submit("이메일 인증에 실패했습니다") {
                            val verification = guest.verify(normalizedEmail, code)
                            history = verification.appeals
                            token = verification.verificationToken
                            steps.notice = verification.message ?: "이메일 인증을 완료했습니다"
                        }
                    }) { Text("이메일 인증") }
                }
            } else {
                FeatureField(title, { title = it }, "제목", 100, !steps.busy)
                FeatureField(content, { content = it }, "이의제기 내용", 4_000, !steps.busy, multiline = true)
                Text("${content.length} / 4,000자", style = MaterialTheme.typography.labelMedium)
                Button(enabled = !steps.busy && title.isNotBlank() && content.isNotBlank(), onClick = {
                    steps.submit("이의제기를 제출하지 못했습니다") {
                        try {
                            val result = guest.submit(AppealDraft(title.trim(), content.trim(), normalizedEmail, proof))
                            result.appeal?.let { submitted -> history = listOf(submitted) + history.orEmpty() }
                            title = ""
                            content = ""
                            steps.notice = result.message ?: "이의제기가 접수되었습니다"
                        } finally {
                            clearVerification()
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(if (steps.busy) "처리 중…" else "제출") }
            }
            FeatureError(steps.error)
            steps.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            history?.let { AppealHistory(it) }
        }
    }
}

private fun reportStatus(status: String): String = when (status) {
    "PENDING" -> "접수"
    "REVIEWING" -> "검토 중"
    "ACCEPTED" -> "수용"
    "RESOLVED" -> "처리 완료"
    "REJECTED" -> "기각"
    "CANCELED" -> "취소"
    else -> status
}

private fun sanctionLabel(type: String): String = when (type) {
    "NONE" -> "조치 없음"
    "WARNING" -> "경고"
    "CONTENT_DELETE" -> "콘텐츠 삭제"
    "TEMPORARY_SUSPEND" -> "일시 정지"
    "PERMANENT_BAN" -> "영구 정지"
    "REGISTER_WORD" -> "금칙어 등록"
    else -> type
}
