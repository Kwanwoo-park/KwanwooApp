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
import com.kwanwoo.app.data.AppealContext
import com.kwanwoo.app.data.AppealDraft
import com.kwanwoo.app.data.FollowListType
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
import com.kwanwoo.app.data.loadAppealContext
import com.kwanwoo.app.data.loadFollowing
import com.kwanwoo.app.data.loadReports
import com.kwanwoo.app.data.setFollowing
import com.kwanwoo.app.data.submitAppeal
import kotlinx.coroutines.launch

private data class FollowListEntry(val member: RemoteMember, val following: Boolean)

@Composable
internal fun FollowScreen(
    api: KwanwooApi, member: RemoteMember, viewer: String, initialType: FollowListType,
    onBack: () -> Unit, onMember: (RemoteMember) -> Unit, onUnauthorized: () -> Unit,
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
        FeaturePager(member.email to type, "표시할 회원이 없습니다", onUnauthorized, key = { it.member.email }, load = { page ->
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
                if (entry.member.email != viewer) FollowToggle(api, entry.member.email, entry.following, onUnauthorized)
            }
            HorizontalDivider()
        }
    }
}

@Composable
internal fun FollowProfileActions(
    api: KwanwooApi, viewerEmail: String, profile: RemoteMember, onList: (FollowListType) -> Unit,
    onReport: (() -> Unit)?, onUnauthorized: () -> Unit,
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
            TextButton(onClick = { onList(type) }) { Text(type.label) }
        }
    }
    if (otherMember) {
        following?.let { FollowToggle(api, profile.email, it, onUnauthorized) }
        FeatureError(error) { retry++ }
        if (onReport != null) TextButton(onClick = onReport) { Text("회원 신고") }
    }
}

@Composable
internal fun FollowToggle(api: KwanwooApi, email: String, initiallyFollowing: Boolean, onUnauthorized: () -> Unit) {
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
internal fun ReportsScreen(api: KwanwooApi, onBack: () -> Unit, onAppeal: () -> Unit, onUnauthorized: () -> Unit) {
    var revision by remember { mutableIntStateOf(0) }
    var cancel by remember { mutableStateOf<RemoteReport?>(null) }
    FeaturePage("내 신고", onBack, trailing = { TextButton(onClick = onAppeal) { Text("이의제기") } }) {
        FeaturePager(revision, "제출한 신고가 없습니다", onUnauthorized, key = { it.id }, load = { page ->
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
        ConfirmFeatureAction(
            "신고를 취소할까요?", confirmLabel = "신고 취소", onDismiss = { cancel = null },
            onUnauthorized = onUnauthorized, action = { api.cancelReport(report.id) }, onSuccess = { cancel = null; revision++ },
        )
    }
}

@Composable
internal fun AppealScreen(api: KwanwooApi, loggedIn: Boolean, onBack: () -> Unit, onUnauthorized: () -> Unit) {
    val scope = rememberCoroutineScope()
    val guest = remember(api) { GuestAppeal(api) }
    var context by remember(loggedIn) { mutableStateOf<AppealContext?>(null) }
    var contextError by remember(loggedIn) { mutableStateOf<String?>(null) }
    var revision by remember(loggedIn) { mutableIntStateOf(0) }
    var email by remember { mutableStateOf("") }
    var verifiedEmail by remember { mutableStateOf<String?>(null) }
    var sentEmail by remember { mutableStateOf<String?>(null) }
    var codeWindow by remember { mutableStateOf<VerificationWindow?>(null) }
    var resendWindow by remember { mutableStateOf<VerificationWindow?>(null) }
    var code by remember { mutableStateOf("") }
    var token by remember { mutableStateOf<String?>(null) }
    var sanctionId by remember { mutableStateOf<Long?>(null) }
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(loggedIn, revision) {
        if (!loggedIn) return@LaunchedEffect
        contextError = null
        try {
            context = api.loadAppealContext()
        } catch (exception: Exception) {
            contextError = exception.requestError("이의제기 정보를 불러오지 못했습니다", onUnauthorized)
        }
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
                error = exception.requestError(fallback, if (loggedIn) onUnauthorized else ({}))
            } finally {
                busy = false
            }
        }
    }

    val info = context
    val normalizedEmail = email.trim()
    val verified = verifiedEmail == normalizedEmail && token != null
    val codeSeconds = remainingVerificationSeconds(codeWindow)
    val resendSeconds = remainingVerificationSeconds(resendWindow)
    FeaturePage("이의제기", { if (!busy) onBack() }) {
        FeatureForm {
            if (loggedIn) {
                if (info == null && contextError == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                FeatureError(contextError) { revision++ }
                val sanctions = info?.sanctions.orEmpty()
                if (sanctions.isNotEmpty()) {
                    Text("적용된 제재", style = MaterialTheme.typography.titleMedium)
                    sanctions.forEach { sanction ->
                        Text(listOfNotNull(sanction.targetType?.label, sanctionLabel(sanction.sanctionType)).joinToString(" · "))
                        sanction.reportReason?.let { Text("신고 사유 · ${it.label}", style = MaterialTheme.typography.bodySmall) }
                        sanction.sanctionReason?.let { Text("제재 사유 · $it", style = MaterialTheme.typography.bodySmall) }
                        sanction.reportDescription?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Text("적용 ${sanction.startedAt.replace('T', ' ').take(16)}", style = MaterialTheme.typography.bodySmall)
                        sanction.expiredAt?.let { Text("만료 ${it.replace('T', ' ').take(16)}", style = MaterialTheme.typography.bodySmall) }
                        HorizontalDivider()
                    }
                    val chosen = sanctions.firstOrNull { it.sanctionId == sanctionId }
                    FeatureChoice(chosen?.let { sanctionLabel(it.sanctionType) } ?: "제재 선택 (선택)", listOf(null) + sanctions, {
                        it?.let { value -> "${sanctionLabel(value.sanctionType)} · ${value.startedAt.take(10)}" } ?: "관련 제재 없음"
                    }, !busy) { sanctionId = it?.sanctionId }
                }
            } else {
                FeatureField(email, { next ->
                    if (next.trim() != normalizedEmail) {
                        verifiedEmail = null
                        sentEmail = null
                        token = null
                        codeWindow = null
                        resendWindow = null
                        notice = null
                        code = ""
                    }
                    email = next
                }, "가입 이메일", 254, !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                if (!verified) {
                    TextButton(enabled = !busy && '@' in normalizedEmail && resendSeconds == 0L, onClick = {
                        submitStep("인증번호를 보내지 못했습니다") {
                            val result = guest.sendCode(normalizedEmail)
                            sentEmail = normalizedEmail
                            code = ""
                            codeWindow = VerificationWindow(result.expiresInSeconds)
                            resendWindow = VerificationWindow(60)
                            notice = result.message ?: "인증번호를 보냈습니다"
                        }
                    }) { Text(if (resendSeconds > 0) "${resendSeconds}초 후 다시 받기" else "인증번호 보내기") }
                    if (sentEmail == normalizedEmail) {
                        Text(if (codeSeconds > 0) "남은 시간 ${verificationTime(codeSeconds)}" else "인증번호가 만료되었습니다")
                        FeatureField(code, { code = it.filter { character -> character in '0'..'9' } }, "인증번호 6자리", 6, !busy && codeSeconds > 0,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        TextButton(enabled = !busy && codeSeconds > 0 && code.length == 6, onClick = {
                            submitStep("이메일 인증에 실패했습니다") {
                                token = guest.verify(normalizedEmail, code)
                                verifiedEmail = normalizedEmail
                                notice = "이메일 인증을 완료했습니다"
                            }
                        }) { Text("이메일 인증") }
                    }
                }
            }
            if (loggedIn && info != null || !loggedIn && verified) {
                FeatureField(title, { title = it }, "제목", 100, !busy)
                FeatureField(content, { content = it }, "이의제기 내용", 4000, !busy, multiline = true)
                Button(enabled = !busy && title.isNotBlank() && content.isNotBlank(), onClick = {
                    submitStep("이의제기를 제출하지 못했습니다") {
                        if (loggedIn) {
                            api.submitAppeal(AppealDraft(title.trim(), content.trim(), sanctionId = sanctionId))
                            revision++
                        } else {
                            guest.submit(AppealDraft(title.trim(), content.trim(), email = normalizedEmail, verificationToken = token))
                            token = null
                            sentEmail = null
                            verifiedEmail = null
                            codeWindow = null
                        }
                        title = ""
                        content = ""
                        notice = "이의제기가 접수되었습니다"
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "처리 중…" else "제출") }
            }
            FeatureError(error)
            notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            if (info != null) {
                HorizontalDivider()
                Text("제출 내역", style = MaterialTheme.typography.titleMedium)
                if (info.appeals.isEmpty()) Text("제출한 이의제기가 없습니다")
                info.appeals.forEach { appeal ->
                    Text(appeal.title, style = MaterialTheme.typography.titleSmall)
                    Text("${reportStatus(appeal.status)} · ${appeal.registerTime.take(10)}", style = MaterialTheme.typography.labelMedium)
                    Text(appeal.content)
                    HorizontalDivider()
                }
            }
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
