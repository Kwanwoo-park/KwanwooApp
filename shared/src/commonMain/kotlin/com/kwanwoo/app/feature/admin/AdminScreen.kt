package com.kwanwoo.app.feature.admin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.design.*
import com.kwanwoo.app.feature.studio.Action
import com.kwanwoo.app.feature.studio.Strip
import com.kwanwoo.app.feature.studio.Tile
import com.kwanwoo.app.ui.*
import com.kwanwoo.app.feature.studio.*
import com.kwanwoo.app.feature.admin.Section.*
import io.ktor.client.request.*
import io.ktor.client.call.body
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import com.kwanwoo.app.feature.chat.rememberTransfers

internal class Confirmation(val description: String, val action: suspend KwanwooApi.() -> Unit)

@Composable
internal fun AdminScreen(
    api: KwanwooApi, route: com.kwanwoo.app.core.navigation.FeatureRoute.Admin, back: () -> Unit, unauthorized: () -> Unit,
    logout: () -> Unit, videos: () -> Unit, source: (String) -> Unit,
    profile: (RemoteMember) -> Unit,
) {
    val query = route.query
    val section = query.section
    val group = section.group
    val panel = rememberPanel(api, unauthorized)
    val scope = rememberCoroutineScope()
    val operations = remember(api) { StudioPanel(api, scope, unauthorized) }
    val available = !panel.busy && !operations.busy
    var confirm by remember { mutableStateOf<Confirmation?>(null) }
    fun go(next: AdminQuery) {
        if (!available) return
        route.query = next
        panel.message = ""
        operations.message = ""
    }
    FeaturePage("관리자", back, trailing = {
        TextButton(onClick = { if (section == OPS) operations.refresh() else panel.reload() }, enabled = available) {
            Text("새로고침")
        }
    }) {
        Column(Modifier.padding(horizontal = 12.dp)) {
            Strip {
                Section.entries.distinctBy { it.group }.forEach { first ->
                    FilterChip(group == first.group, { go(AdminQuery(first)) }, { Text(first.group) }, enabled = available)
                }
            }
            val pages = Section.entries.filter { it.group == group }
            if (pages.size > 1) Strip {
                pages.forEach { page ->
                    FilterChip(page == section, { go(AdminQuery(page)) }, { Text(page.title) }, enabled = available)
                }
                if (group == PEOPLE.group) Action("추천 영상 편집", available, videos)
            }
            if (section != OPS) panel.Status()
        }
        if (section == OPS) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (operations.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (operations.message.isNotEmpty()) Text(operations.message, color = MaterialTheme.colorScheme.primary)
                operations.Ops(query.filters["trace"].orEmpty())
            }
        } else if (section == RECOVERY) {
            RecoverySettings(panel, logout, unauthorized) { confirm = it }
        } else if (section == LOGIN_STATS || section == CACHE_STATS || section == KAFKA_ACTIVITY) {
            key(query) {
                panel.Load(query, { adminPage(query) }) { page ->
                    FeatureForm {
                        when (section) {
                            LOGIN_STATS -> LoginStats(page.data) { go(AdminQuery(BLOCK)) }
                            CACHE_STATS -> CacheStats(page.data)
                            KAFKA_ACTIVITY -> ActivityStats(page.data, panel, ::go) { confirm = it }
                        }
                    }
                }
            }
        } else key(query) {
            val state = rememberLazyListState()
            panel.Load(query, { adminPage(query) }) { page ->
                LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { Filters(query, page, ::go) }
                    item {
                        when (section) {
                            FILES -> FileUpload(api, panel, unauthorized)
                            BLOCK, WORDS, INCIDENTS, ROOMS -> AdminTools(section, page) { confirm = it }
                            else -> Unit
                        }
                        if (section != ALL_POSTS && page.summary.isNotEmpty()) Tile(section.title) { Details(page.summary) }
                        if (page.key != null && page.rows.isEmpty()) Text("표시할 항목이 없습니다.", Modifier.padding(12.dp))
                    }
                    items(page.rows) { row ->
                        key(row) {
                            val name = listOf("name", "title", "word", "originalFilename", "topic", "email", "requestPath", "ipAddress",
                                "destination", "author", "reporterName", "memberName").firstNotNullOfOrNull { row.str(it).ifBlank { null } }
                            val label = (name ?: section.title) + row.str("id").takeIf { it.isNotEmpty() }?.let { "  #$it" }.orEmpty()
                            Tile(label) {
                                Details(row)
                                if (section in setOf(ALL_POSTS, PEOPLE, ONLINE, NEW) && row.str("email").isNotBlank()) {
                                    Action(if (section == ALL_POSTS) "작성자 프로필" else "프로필 보기") {
                                        profile(RemoteMember(email = row.str("email"), name = name.orEmpty(), profile = row.str("profile")))
                                    }
                                }
                                AdminActions(api, query, row, page, label, panel, unauthorized, ::go, source) { confirm = it }
                            }
                        }
                    }
                    item {
                        val next = page.next(query.index)
                        if (query.index > 0 || next != null) Strip {
                            Action("이전", query.index > 0) { go(query.copy(cursors = query.cursors.dropLast(1))) }
                            Text("${query.index + 1}쪽", Modifier.padding(12.dp))
                            Action("다음", next != null) { next?.let { go(query.copy(cursors = query.cursors + it)) } }
                        }
                    }
                }
            }
        }
    }
    confirm?.let { op ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("관리 작업 확인") },
            text = { Text(op.description) },
            dismissButton = { TextButton({ confirm = null }) { Text("취소") } },
            confirmButton = { Button({ confirm = null; panel.submit("처리했습니다.", request = op.action) }) { Text("확인") } })
    }
}

@Composable
private fun FileUpload(api: KwanwooApi, panel: RemotePanel, unauthorized: () -> Unit) {
    var uploading by remember { mutableStateOf(false) }
    val picker = rememberTransfers(upload = { name, size, input ->
        uploading = true
        try {
            api.uploadAdminFile(name, size, input)
            panel.message = "파일을 올렸습니다."
            panel.reload()
        } catch (e: Exception) {
            panel.message = e.requestError("파일 크기와 이름을 확인하세요.", unauthorized).orEmpty()
        } finally { uploading = false }
    }, download = { _, _ -> }, failure = { panel.message = it })
    Action(if (uploading) "파일 전송 중…" else "파일 선택 후 업로드", !uploading, picker.choose)
}

@Composable
private fun Filters(query: AdminQuery, page: AdminPage, go: (AdminQuery) -> Unit) {
    fun set(key: String, value: String) = go(AdminQuery(query.section, query.filters + (key to value)))
    @Composable fun options(key: String, values: String, default: String = "") {
        val current = query.filters[key] ?: default
        Strip {
            values.split('|').forEach { option ->
                val code = option.substringBefore('=')
                FilterChip(current == code, { set(key, code) }, { Text(option.substringAfter('=')) })
            }
        }
    }
    when (query.section) {
        ROOMS -> {
            var input by remember { mutableStateOf(query.filters["query"].orEmpty()) }
            Row {
                Field(input, "방 이름 또는 ID", Modifier.weight(1f)) { input = it }
                Action("검색") { set("query", input.trim()) }
            }
        }
        DISK -> {
            val path = page.data.str("path")
            Strip {
                page.data.list("roots").forEach { root ->
                    Action(root.str("label")) { go(AdminQuery(DISK, mapOf("root" to root.str("id")))) }
                }
                if (path.isNotBlank()) Action("상위 폴더") { set("path", path.substringBeforeLast('/', "")) }
            }
        }
        REPORT, REVIEWING -> if (query.filters["reportId"] != null) Action("신고 목록") { go(AdminQuery(query.section)) }
        HISTORY -> if (query.filters["id"] != null) Action("전체 이력") { go(AdminQuery(HISTORY)) }
            else options("status", "=전체|4xx|5xx")
        REDIS -> options("target", "SERVICE=서비스|MEMO=메모", "SERVICE")
        DEAD -> options("status", "=전체|NEW=신규|REPLAY_PENDING=대기|REPLAYED=완료|REPLAY_FAILED=실패")
        RESOLVED -> options("status", "=전체|RESOLVED=처리 완료|REJECTED=반려")
        LEDGER -> {
            options("days", "7=7일|30=30일|90=90일|0=전체 기간", "7")
            options("type", "=모든 거래|TRANSFER=이체|DEPOSIT=입금|WITHDRAWAL=출금|PAYMENT=결제|REFUND=환불|FEE=수수료|CANCEL=취소|INTEREST=이자|TERMINATION=해지|SAVINGS_PAYMENT=적금 납입|TIME_DEPOSIT_OPENING=예금 개설")
        }
        LOGS -> {
            options("broker", "=전체|KAFKA|REDIS")
            options("operation", "=동작 전체|QUEUE|PUBLISH|CONSUME|CONSUMER_RETRY|REPLAY")
            options("outcome", "=결과 전체|QUEUED|SUCCESS|FAILED|RETRY_SCHEDULED|DEAD_LETTER|DLT_PUBLISHED|DUPLICATE|SKIPPED|NO_SUBSCRIBERS|DISCARDED")
            options("hours", "1=1시간|6=6시간|24=하루|72=3일|168=7일", "24")
        }
        else -> Unit
    }
}

@Composable
internal fun Field(value: String, label: String, modifier: Modifier = Modifier.fillMaxWidth(), edit: (String) -> Unit) {
    OutlinedTextField(value, edit, modifier, label = { Text(label) }, singleLine = true)
}

private val labels = mapOf(
    "id" to "번호", "targetId" to "대상 번호", "reporterId" to "신고자 번호", "updateTime" to "수정 시각",
    "state" to "진행 상태", "action" to "조치", "operatorId" to "처리자 번호", "incidentId" to "장애 번호",
    "memberId" to "회원 번호", "memberName" to "회원 이름", "buildId" to "빌드", "note" to "메모",
    "roomId" to "방 ID", "roomName" to "방 이름", "transactionTime" to "거래 시각", "visibility" to "공개 범위",
    "name" to "이름", "report" to "신고 내용", "status" to "상태", "role" to "권한", "title" to "제목",
    "createdAt" to "생성 시각", "email" to "이메일", "registerTime" to "등록 시각", "lastLoginTime" to "최근 로그인",
    "reporterEmail" to "신고자 이메일", "reporterName" to "신고자", "description" to "설명", "snapshot" to "당시 내용",
    "reason" to "사유", "reasonDetail" to "상세 사유", "reportMemo" to "검토 메모", "targetType" to "신고 대상",
    "history" to "이력", "message" to "메시지", "submittedAt" to "접수 시각", "phone" to "연락처", "birth" to "생년월일",
    "word" to "단어", "risk" to "위험도", "totalElements" to "전체 항목", "totalPages" to "전체 쪽수", "count" to "건수",
    "occurredAt" to "발생 시각", "acknowledged" to "확인 여부", "requestPath" to "요청 경로", "httpStatus" to "응답 코드",
    "blockedAt" to "차단 시각", "emailBlocks" to "차단 이메일", "originalFilename" to "파일 이름", "participantCount" to "참여자 수",
    "activeSessions" to "접속자 수", "deployment" to "배포", "traffic" to "접속 현황", "queues" to "처리 대기",
    "memory" to "메모리", "disk" to "디스크", "ipAddress" to "IP 주소", "totals" to "합계", "amount" to "금액",
)
private val sensitive = Regex("password|token|secret|cookie|authorization|digest|privatekey", RegexOption.IGNORE_CASE)

private val values = mapOf(
    "USER" to "일반 회원", "ADMIN" to "관리자", "DENIED" to "차단됨", "PENDING" to "접수", "REVIEWING" to "검토 중",
    "RESOLVED" to "처리 완료", "ACCEPTED" to "승인", "REJECTED" to "반려", "CANCELED" to "취소",
    "RECEIVED" to "접수", "INVESTIGATING" to "재현 중", "FIXED" to "수정 완료", "DUPLICATE" to "중복",
    "SPAM" to "스팸", "ABUSE" to "욕설", "HATE" to "혐오 표현", "SEXUAL" to "음란물", "FRAUD" to "사기",
    "PERSONAL_INFO" to "개인정보", "COPYRIGHT" to "저작권", "ETC" to "기타", "BOARD" to "게시글",
    "COMMENT" to "댓글", "MEMBER" to "회원", "CHAT_MESSAGE" to "채팅 메시지", "NONE" to "없음",
    "TEMPLATE" to "템플릿", "FORBIDDEN_WORD" to "금칙어 신청", "REGISTER_WORD" to "금칙어 등록",
    "CONTENT_DELETE" to "콘텐츠 삭제", "WARNING" to "경고", "TEMPORARY_SUSPEND" to "임시 정지",
    "PERMANENT_BAN" to "영구 차단", "PROPOSAL" to "신청", "EXAMINE" to "검토", "APPROVAL" to "승인",
    "LOW" to "낮음", "MIDDLE" to "보통", "HIGH" to "높음", "PUBLIC" to "전체 공개", "PRIVATE" to "비공개",
)
private val codedFields = setOf("role", "status", "state", "reason", "targetType", "action", "risk", "visibility")

internal fun adminLines(data: JsonElement, prefix: String = "", field: String = ""): List<String> = buildList {
    when (data) {
        is JsonObject -> data.forEach { (key, value) ->
            if (!sensitive.containsMatchIn(key)) {
                val label = if (key == "targetId" && data.str("targetType") == "FORBIDDEN_WORD") "신청 단어" else labels[key] ?: key
                addAll(adminLines(value, prefix + label + " · ", key))
            }
        }
        is JsonArray -> data.forEachIndexed { index, item -> addAll(adminLines(item, "$prefix${index + 1} · ")) }
        is JsonPrimitive -> data.contentOrNull?.takeIf { it.isNotBlank() }?.let {
            val display = when {
                field in codedFields -> values[it] ?: it
                !data.isString && it == "true" -> "예"
                !data.isString && it == "false" -> "아니요"
                else -> it
            }
            add(prefix + display)
        }
    }
}

@Composable
internal fun Details(obj: JsonObject) {
    val lines = remember(obj) { adminLines(obj) }
    var count by remember(obj) { mutableIntStateOf(7) }
    if (lines.isNotEmpty()) Text(lines.take(count).joinToString("\n"), style = MaterialTheme.typography.bodyMedium)
    if (lines.size > 7) Strip {
        if (count < lines.size) Action("더 보기 (${lines.size - count})") { count += 30 }
        if (count > 7) Action("접기") { count = 7 }
    }
}
