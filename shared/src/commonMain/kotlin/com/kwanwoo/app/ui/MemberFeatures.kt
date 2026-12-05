package com.kwanwoo.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.ForbiddenRisk
import com.kwanwoo.app.data.ForbiddenStatus
import com.kwanwoo.app.data.ForbiddenWord
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.MailVerification
import com.kwanwoo.app.data.PasswordRecovery
import com.kwanwoo.app.data.PhotoAttachment
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.absoluteServerUrl
import com.kwanwoo.app.data.changePassword
import com.kwanwoo.app.data.changeProfilePhoto
import com.kwanwoo.app.data.completeContactInfo
import com.kwanwoo.app.data.findMemberEmail
import com.kwanwoo.app.data.loadForbiddenWords
import com.kwanwoo.app.data.loadMemberContact
import com.kwanwoo.app.data.proposeForbiddenWord
import com.kwanwoo.app.data.rememberPhotoPicker
import com.kwanwoo.app.data.sendPasswordChangeCode
import com.kwanwoo.app.data.verifyPasswordChangeCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

internal class VerificationWindow(seconds: Long) {
    private val duration = seconds.coerceIn(0, 3_600)
    private val began = TimeSource.Monotonic.markNow()
    fun remaining(): Long = (duration - began.elapsedNow().inWholeSeconds).coerceAtLeast(0)
}

@Composable
internal fun remainingVerificationSeconds(window: VerificationWindow?): Long {
    var remaining by remember(window) { mutableStateOf(window?.remaining() ?: 0L) }
    LaunchedEffect(window) {
        while (window != null && remaining > 0) {
            delay(250)
            remaining = window.remaining()
        }
    }
    return remaining
}

internal fun verificationTime(remaining: Long): String = "${remaining / 60}:${(remaining % 60).toString().padStart(2, '0')}"

@Composable
internal fun PasswordScreen(
    api: KwanwooApi,
    member: RemoteMember?,
    onBack: () -> Unit,
    onCompleted: () -> Unit,
    onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val recovery = remember(api) { PasswordRecovery(api) }
    var email by remember(member?.email) { mutableStateOf(member?.email.orEmpty()) }
    var findByInfo by remember { mutableStateOf(false) }
    var contact by remember { mutableStateOf("") }
    var birthday by remember { mutableStateOf<String?>(null) }
    var pickBirthday by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var codeWindow by remember { mutableStateOf<VerificationWindow?>(null) }
    var resendWindow by remember { mutableStateOf<VerificationWindow?>(null) }
    var verifiedWindow by remember { mutableStateOf<VerificationWindow?>(null) }
    var proof by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val codeSeconds = remainingVerificationSeconds(codeWindow)
    val cooldown = remainingVerificationSeconds(resendWindow)
    val verified = remainingVerificationSeconds(verifiedWindow) > 0
    val normalizedEmail = email.trim()

    fun runStep(fallback: String, operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        notice = null
        scope.launch {
            try {
                operation()
            } catch (exception: Exception) {
                error = exception.requestError(fallback, onUnauthorized)
            } finally {
                busy = false
            }
        }
    }

    FeaturePage(if (member == null) "아이디·비밀번호 찾기" else "비밀번호 변경", { if (!busy) onBack() }) {
        FeatureForm {
            if (member == null && codeWindow == null && !verified) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!findByInfo, { findByInfo = false; error = null }, enabled = !busy, label = { Text("이메일로 찾기") })
                FilterChip(findByInfo, { findByInfo = true; error = null }, enabled = !busy, label = { Text("회원 정보로 찾기") })
            }
            if (findByInfo && codeWindow == null && !verified) {
                FeatureField(contact, { contact = it.filter(Char::isDigit) }, "전화번호", 20, !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                TextButton(enabled = !busy, onClick = { pickBirthday = true }) { Text(birthday ?: "생년월일 선택") }
                Button(enabled = !busy && contact.isNotEmpty() && birthday != null, onClick = {
                    runStep("일치하는 회원 정보를 찾지 못했습니다") {
                        email = api.findMemberEmail(requireNotNull(birthday), contact)
                        notice = "가입 이메일에 인증번호를 보낼 수 있습니다"
                        findByInfo = false
                    }
                }) { Text("계정 찾기") }
            } else {
                if (member != null) Text(member.email)
                else FeatureField(email, { email = it }, "가입 이메일", 254, !busy && codeWindow == null && !verified,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                if (!verified) {
                    TextButton(enabled = !busy && '@' in normalizedEmail && cooldown == 0L, onClick = {
                        runStep("인증번호를 보내지 못했습니다") {
                            val sent = if (member == null) recovery.send(normalizedEmail)
                            else {
                                api.sendPasswordChangeCode()
                                MailVerification()
                            }
                            code = ""
                            codeWindow = VerificationWindow(sent.expiresInSeconds)
                            resendWindow = VerificationWindow(sent.resendAfterSeconds)
                            notice = "인증번호를 이메일로 보냈습니다"
                        }
                    }) { Text(if (cooldown > 0) "${cooldown}초 후 다시 받기" else "인증번호 보내기") }
                    if (codeWindow != null) {
                        Text(if (codeSeconds > 0) "남은 시간 ${verificationTime(codeSeconds)}" else "인증번호가 만료되었습니다")
                        FeatureField(code, { code = it.filter { digit -> digit in '0'..'9' } }, "인증번호 6자리", 6, !busy && codeSeconds > 0,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        TextButton(enabled = !busy && codeSeconds > 0 && code.length == 6, onClick = {
                            runStep("이메일 인증에 실패했습니다") {
                                val expiry = if (member == null) {
                                    val result = recovery.verify(normalizedEmail, code)
                                    proof = checkNotNull(result.verificationToken)
                                    result.expiresInSeconds
                                } else {
                                    api.verifyPasswordChangeCode(code)
                                    300L
                                }
                                verifiedWindow = VerificationWindow(expiry)
                                codeWindow = null
                                code = ""
                                notice = "이메일 인증을 완료했습니다"
                            }
                        }) { Text("인증 확인") }
                        if (member == null) TextButton(enabled = !busy, onClick = {
                            codeWindow = null
                            resendWindow = null
                            code = ""
                            error = null
                            notice = null
                        }) { Text("이메일 다시 입력") }
                    }
                } else {
                    OutlinedTextField(
                        password, { password = it }, label = { Text("새 비밀번호") }, modifier = Modifier.fillMaxWidth(),
                        enabled = !busy, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    OutlinedTextField(
                        confirmation, { confirmation = it }, label = { Text("새 비밀번호 확인") }, modifier = Modifier.fillMaxWidth(),
                        enabled = !busy, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    if (confirmation.isNotEmpty() && password != confirmation) FeatureError("비밀번호가 일치하지 않습니다")
                    Button(enabled = !busy && password.isNotBlank() && password == confirmation, onClick = {
                        runStep("비밀번호를 변경하지 못했습니다") {
                            if (member == null) recovery.change(normalizedEmail, password, checkNotNull(proof))
                            else api.changePassword(password)
                            onCompleted()
                        }
                    }) { Text("비밀번호 변경") }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            FeatureError(error)
        }
    }
    if (pickBirthday) TodoDatePicker(birthday, false, null, { pickBirthday = false }, clearLabel = "생년월일 지우기") {
        birthday = it
        pickBirthday = false
    }
}

@Composable
internal fun ContactInformationScreen(api: KwanwooApi, onBack: () -> Unit, onSaved: () -> Unit, onUnauthorized: () -> Unit) {
    val scope = rememberCoroutineScope()
    var phone by remember { mutableStateOf("") }
    var birth by remember { mutableStateOf<String?>(null) }
    var showDate by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var readError by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(api, attempt) {
        loading = true
        readError = null
        try {
            val contact = api.loadMemberContact()
            if (phone.isBlank()) phone = contact.phone
            if (birth == null) birth = contact.birth
        } catch (exception: Exception) {
            readError = exception.requestError("기존 회원 정보를 불러오지 못했습니다", onUnauthorized)
        } finally {
            loading = false
        }
    }
    FeaturePage("전화번호·생년월일", { if (!busy) onBack() }) {
        FeatureForm {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            FeatureError(readError) { attempt++ }
            FeatureField(phone, { phone = it.filter { digit -> digit in '0'..'9' } }, "전화번호", 20, !busy && !loading,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
            TextButton(enabled = !busy && !loading, onClick = { showDate = true }) { Text(birth ?: "생년월일 선택") }
            FeatureError(error)
            Button(enabled = !busy && !loading && phone.isNotBlank() && birth != null, onClick = {
                if (!busy) scope.launch {
                    busy = true
                    error = null
                    try {
                        api.completeContactInfo(phone, requireNotNull(birth))
                        onSaved()
                    } catch (exception: Exception) {
                        error = exception.requestError("회원 정보를 저장하지 못했습니다", onUnauthorized)
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (busy) "저장 중…" else "저장") }
        }
    }
    if (showDate) TodoDatePicker(birth, false, null, { showDate = false }, clearLabel = "생년월일 지우기") {
        birth = it
        showDate = false
    }
}

@Composable
internal fun ProfilePhotoDialog(
    api: KwanwooApi,
    member: RemoteMember,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    onUnauthorized: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<PhotoAttachment?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val selected = photo
    DisposableEffect(selected) { onDispose { selected?.discard() } }
    val choose = rememberPhotoPicker(1) { result ->
        error = result.error
        if (!busy) result.photos.firstOrNull()?.let { photo = it }
        result.photos.drop(if (busy) 0 else 1).forEach(PhotoAttachment::discard)
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("프로필 사진 변경") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (selected == null) Avatar(member.name, Modifier.size(76.dp), imageUrl = member.profile.absoluteServerUrl())
                else AttachmentPreviews(listOf(selected), !busy) { photo = null }
                TextButton(enabled = !busy, onClick = choose) { Text("사진 선택") }
                FeatureError(error)
            }
        },
        confirmButton = { TextButton(enabled = !busy && selected != null, onClick = {
            if (!busy && selected != null) scope.launch {
                busy = true
                error = null
                try {
                    api.changeProfilePhoto(selected)
                    onSaved()
                } catch (exception: Exception) {
                    error = exception.requestError("프로필 사진을 변경하지 못했습니다", onUnauthorized)
                } finally {
                    busy = false
                }
            }
        }) { Text(if (busy) "저장 중…" else "변경") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
internal fun ForbiddenWordsScreen(api: KwanwooApi, onBack: () -> Unit, onUnauthorized: () -> Unit) {
    var status by remember { mutableStateOf(ForbiddenStatus.PROPOSAL) }
    var search by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var words by remember { mutableStateOf<List<ForbiddenWord>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var proposing by remember { mutableStateOf(false) }
    LaunchedEffect(query, status, revision) {
        words = null
        error = null
        try {
            words = api.loadForbiddenWords(status, query)
        } catch (exception: Exception) {
            error = exception.requestError("금지어를 불러오지 못했습니다", onUnauthorized)
        }
    }
    FeaturePage("금지어", onBack, trailing = { TextButton(onClick = { proposing = true }) { Text("신청하기") } }) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            FeatureField(search, { search = it }, "단어 검색", 255)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ForbiddenStatus.entries.forEach { stage ->
                    FilterChip(query.isBlank() && status == stage, { query = ""; search = ""; status = stage }, label = { Text(stage.label) })
                }
                TextButton(enabled = search.isNotBlank(), onClick = { query = search.trim() }) { Text("검색") }
            }
            if (query.isNotBlank()) Text("검색 결과 · $query")
            FeatureError(error) { revision++ }
            if (words == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(words.orEmpty(), key = { it.id }) { entry ->
                Text(entry.word, style = MaterialTheme.typography.titleMedium)
                Text("${entry.status.label} · 위험도 ${entry.risk.label}", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
            }
            if (words?.isEmpty() == true) item { Text("표시할 금지어가 없습니다") }
        }
    }
    if (proposing) {
        val scope = rememberCoroutineScope()
        var word by remember { mutableStateOf("") }
        var risk by remember { mutableStateOf(ForbiddenRisk.LOW) }
        var busy by remember { mutableStateOf(false) }
        var submitError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (!busy) proposing = false },
            title = { Text("금지어 신청") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FeatureField(word, { word = it }, "신청할 단어", 255, !busy)
                    FeatureChoice("위험도 ${risk.label}", ForbiddenRisk.entries, { it.label }, !busy) { risk = it }
                    FeatureError(submitError)
                }
            },
            confirmButton = { TextButton(enabled = !busy && word.isNotBlank(), onClick = {
                if (!busy) scope.launch {
                    busy = true
                    submitError = null
                    try {
                        api.proposeForbiddenWord(word.trim(), risk)
                        proposing = false
                        query = ""
                        search = ""
                        status = ForbiddenStatus.PROPOSAL
                        revision++
                    } catch (exception: Exception) {
                        submitError = exception.requestError("금지어를 신청하지 못했습니다", onUnauthorized)
                    } finally {
                        busy = false
                    }
                }
            }) { Text("신청") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { proposing = false }) { Text("취소") } },
        )
    }
}
