package com.kwanwoo.app.ui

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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import com.kwanwoo.app.data.RemoteAppeal
import com.kwanwoo.app.data.AppealContext
import com.kwanwoo.app.data.AppealDraft
import com.kwanwoo.app.data.FollowListType
import com.kwanwoo.app.data.ProfileInfo
import com.kwanwoo.app.data.GuestAppeal
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.nextPageIndex
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteReport
import com.kwanwoo.app.data.ReportDraft
import com.kwanwoo.app.data.ReportReason
import com.kwanwoo.app.data.ReportTarget
import com.kwanwoo.app.data.absoluteServerUrl
import com.kwanwoo.app.data.cancelReport
import com.kwanwoo.app.data.createReport
import com.kwanwoo.app.data.followsMember
import com.kwanwoo.app.data.isValidAppealEmail
import com.kwanwoo.app.data.loadAppealContext
import com.kwanwoo.app.data.loadFollowing
import com.kwanwoo.app.data.loadReports
import com.kwanwoo.app.data.setFollowing
import kotlinx.coroutines.launch

private data class FollowListEntry(val member: RemoteMember, val following: Boolean)

@Composable
internal fun FollowScreen(
    api: KwanwooApi, member: RemoteMember, viewer: String, initialType: FollowListType,
    onBack: () -> Unit, onMember: (RemoteMember) -> Unit, onFollowChanged: (String) -> Unit, onUnauthorized: () -> Unit,
) {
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
                if (entry.member.email != viewer) FollowToggle(api, entry.member.email, entry.following, onUnauthorized, onFollowChanged)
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
    var following by remember(viewerEmail, profile.email) { mutableStateOf<Boolean?>(null) }
    var error by remember(viewerEmail, profile.email) { mutableStateOf<String?>(null) }
    var retry by remember(viewerEmail, profile.email) { mutableIntStateOf(0) }
    val otherMember = viewerEmail.isNotBlank() && profile.email != viewerEmail
    LaunchedEffect(viewerEmail, profile.email, retry) {
        if (!otherMember) return@LaunchedEffect
        error = null
        try {
            following = api.followsMember(viewerEmail, profile.email)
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
        following?.let { FollowToggle(api, profile.email, it, onUnauthorized, onFollowChanged) }
        FeatureError(error) { retry++ }
        if (onReport != null) TextButton(onClick = onReport) { Text("회원 신고") }
    }
}

@Composable
internal fun FollowToggle(
    api: KwanwooApi, email: String, initiallyFollowing: Boolean, onUnauthorized: () -> Unit, onChanged: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var following by remember(email, initiallyFollowing) { mutableStateOf(initiallyFollowing) }
    var working by remember(email) { mutableStateOf(false) }
    var error by remember(email) { mutableStateOf<String?>(null) }
    Column(horizontalAlignment = Alignment.End) {
        OutlinedButton(enabled = !working, onClick = {
            if (!working) scope.launch {
                working = true
                error = null
                try {
                    val next = !following
                    api.setFollowing(email, next)
                    following = next
                    onChanged(email)
                } catch (exception: Exception) {
                    error = exception.requestError("팔로우 상태를 변경하지 못했습니다", onUnauthorized)
                } finally {
                    working = false
                }
            }
        }) { Text(if (following) "팔로우 취소" else "팔로우") }
        FeatureError(error)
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
    val selected = reason
    val valid = selected != null && description.isNotBlank() && (selected != ReportReason.ETC || detail.isNotBlank())
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("${target.type.label} 신고") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            target.type, target.id, selected,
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
            }) { Text(if (busy) "제출 중…" else "신고 제출") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
internal fun ReportsScreen(api: KwanwooApi, onBack: () -> Unit, onUnauthorized: () -> Unit) {
    var revision by remember { mutableIntStateOf(0) }
    var cancel by remember { mutableStateOf<RemoteReport?>(null) }
    FeaturePage("내 신고", onBack) {
        FeaturePager(remember(revision) { FeaturePagerState() }, "제출한 신고가 없습니다", onUnauthorized, key = { it.id }, load = { page ->
            val response = api.loadReports(page)
            FeatureItems(response.list, (response.page + 1).takeIf { it < response.totalPages })
        }) { report ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${report.targetType.label} · ${report.reason.label}", style = MaterialTheme.typography.titleMedium)
                Text("${reportStatus(report.status)} · ${report.registerTime.take(10)}", style = MaterialTheme.typography.labelMedium)
                if (report.targetId.isNotBlank()) Text("대상 ${report.targetId}", style = MaterialTheme.typography.bodySmall)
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
    val scope = rememberCoroutineScope()
    val guest = remember(api) { GuestAppeal(api) }
    var history by remember(api) { mutableStateOf<List<RemoteAppeal>?>(null) }
    var email by remember { mutableStateOf("") }
    var codeWindow by remember { mutableStateOf<VerificationWindow?>(null) }
    var resendWindow by remember { mutableStateOf<VerificationWindow?>(null) }
    var code by remember { mutableStateOf("") }
    var token by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    fun clearVerification() {
        token = null
        code = ""
        codeWindow = null
    }

    fun submitStep(fallback: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        notice = null
        scope.launch {
            try {
                action()
            } catch (exception: Exception) {
                error = exception.requestError(fallback) {}
            } finally {
                busy = false
            }
        }
    }

    val normalizedEmail = email.trim()
    val validEmail = isValidAppealEmail(normalizedEmail)
    val proof = token
    val codeSeconds = countdownSeconds(codeWindow)
    val resendSeconds = countdownSeconds(resendWindow)
    FeaturePage("계정 차단 이의제기", { if (!busy) onBack() }) {
        FeatureForm {
            Text("차단된 계정의 가입 이메일을 인증하면 내 상소 내역을 확인하거나 새 이의제기를 제출할 수 있습니다.")
            FeatureField(email, { next ->
                if (next.trim() != normalizedEmail) {
                    clearVerification()
                    history = null
                    notice = null
                    error = null
                }
                email = next
            }, "가입 이메일", 254, !busy && proof == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            if (proof == null) {
                Text(
                    "인증번호는 5분 동안 유효합니다. 5회 잘못 입력하면 이 이메일 주소의 인증이 영구 차단됩니다.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (normalizedEmail.isNotEmpty() && !validEmail) FeatureError("이메일 형식을 확인해 주세요")
                TextButton(enabled = !busy && validEmail && resendSeconds == 0L, onClick = {
                    submitStep("인증번호를 보내지 못했습니다") {
                        val result = guest.sendCode(normalizedEmail)
                        code = ""
                        codeWindow = VerificationWindow(result.expiresInSeconds)
                        resendWindow = VerificationWindow(60)
                        notice = result.message ?: "차단된 계정의 이메일이라면 인증번호가 발송됩니다"
                    }
                }) { Text(if (resendSeconds > 0) "${resendSeconds}초 후 다시 받기" else "인증번호 보내기") }
                if (codeWindow != null) {
                    Text(if (codeSeconds > 0) "남은 시간 ${verificationTime(codeSeconds)}" else "인증번호가 만료되었습니다")
                    FeatureField(code, { code = it.filter { character -> character in '0'..'9' } }, "인증번호 6자리", 6,
                        !busy && codeSeconds > 0, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    TextButton(enabled = !busy && validEmail && codeSeconds > 0 && code.length == 6, onClick = {
                        submitStep("이메일 인증에 실패했습니다") {
                            val verification = guest.verify(normalizedEmail, code)
                            history = verification.appeals
                            token = verification.verificationToken
                            notice = verification.message ?: "이메일 인증을 완료했습니다"
                        }
                    }) { Text("이메일 인증") }
                }
            } else {
                FeatureField(title, { title = it }, "제목", 100, !busy)
                FeatureField(content, { content = it }, "이의제기 내용", 4_000, !busy, multiline = true)
                Text("${content.length} / 4,000자", style = MaterialTheme.typography.labelMedium)
                Button(enabled = !busy && title.isNotBlank() && content.isNotBlank(), onClick = {
                    submitStep("이의제기를 제출하지 못했습니다") {
                        try {
                            val result = guest.submit(AppealDraft(title.trim(), content.trim(), normalizedEmail, proof))
                            result.appeal?.let { submitted -> history = listOf(submitted) + history.orEmpty() }
                            title = ""
                            content = ""
                            notice = result.message ?: "이의제기가 접수되었습니다"
                        } finally {
                            clearVerification()
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "처리 중…" else "제출") }
            }
            FeatureError(error)
            notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            history?.let { AppealHistory(it) }
        }
    }
}

@Composable
internal fun <T> FeatureChoice(label: String, options: List<T>, optionLabel: (T) -> String, enabled: Boolean, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled) { Text(label) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(optionLabel(option)) }, onClick = {
                    expanded = false
                    onSelect(option)
                })
            }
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
    else -> type
}
