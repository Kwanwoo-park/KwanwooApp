package com.kwanwoo.app.feature.admin

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kwanwoo.app.data.AdminFile
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.design.*
import com.kwanwoo.app.feature.studio.Action
import com.kwanwoo.app.feature.member.validRequestedWord
import com.kwanwoo.app.feature.studio.Strip
import com.kwanwoo.app.feature.studio.Tile
import com.kwanwoo.app.ui.*
import com.kwanwoo.app.feature.studio.*
import com.kwanwoo.app.feature.admin.Section.*
import io.ktor.client.request.*
import io.ktor.client.call.body
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.*
import kotlinx.coroutines.launch

@Composable
internal fun AdminTools(section: Section, page: AdminPage, confirm: (Confirmation) -> Unit) {
    var value by remember { mutableStateOf("") }
    when (section) {
        BLOCK -> {
            Field(value, "차단할 IP 주소 또는 이메일") { value = it.trim() }
            val mail = '@' in value
            Action(if (mail) "이메일 차단" else "IP 차단", value.isNotBlank()) {
                val input = value
                confirm(Confirmation("$input 주소를 차단할까요?") {
                    val path = if (mail) "/admin/ip-blocks/email" else "/admin/ip-blocks"
                    adminForm(path, mapOf((if (mail) "email" else "ipAddress") to input), requireNotNull(page.auth))
                })
            }
        }
        WORDS -> {
            Text("회원의 금칙어 신청은 신고 접수 내역에서 처리할 수 있습니다.")
            Field(value, "새 금칙어") { value = it.take(100) }
            Strip {
                WordRisk.entries.forEach { risk ->
                    val text = risk.label
                    Action("등록 · $text", validRequestedWord(value)) {
                        val word = value.trim()
                        confirm(Confirmation("‘$word’을 위험도 $text 금칙어로 등록할까요?") {
                            authorizedPost("/api/admin/forbidden/word/save", mapOf("word" to word, "risk" to risk.name, "status" to "APPROVAL"))
                        })
                    }
                }
            }
        }
        INCIDENTS -> if (page.data.num("unacknowledgedCount") > 0) Action("모두 확인") {
            confirm(Confirmation("미확인 장애 전체를 확인 처리할까요?") {
                authorizedRequest("/api/admin/system/incidents/acknowledge-all", HttpMethod.Patch)
            })
        }
        ROOMS -> {
            Field(value, "강제 종료할 통화 ID") { value = it.trim() }
            Action("통화 종료", Regex("[a-zA-Z0-9_-]{1,128}").matches(value)) {
                val id = value
                confirm(Confirmation("통화 $id 참여자 모두의 연결을 종료할까요?") {
                    authorizedRequest("/api/admin/chat/audio-call/$id", HttpMethod.Delete)
                })
            }
        }
        else -> Unit
    }
}

@Composable
internal fun AdminActions(
    api: KwanwooApi, query: AdminQuery, row: JsonObject, page: AdminPage, label: String,
    panel: RemotePanel, unauthorized: () -> Unit, go: (AdminQuery) -> Unit,
    source: (String) -> Unit, confirm: (Confirmation) -> Unit,
) {
    val id = row.num("id")
    var editing by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    fun ask(action: String, request: suspend KwanwooApi.() -> Unit) = confirm(Confirmation("$label\n$action 작업을 실행할까요?", request))
    @Composable fun editor(text: String) {
        Action(if (editing) "접기" else text, !panel.busy) { editing = !editing }
    }
    when (query.section) {
        PEOPLE -> if (id > 0 && row.str("role") != "ADMIN") {
            val banned = row.str("role") == "DENIED"
            val title = if (banned) "차단 해제" else "차단"
            Strip {
                Action(title) {
                    ask(title) {
                        authorizedRequest("/api/admin/member/" + if (banned) "permit" else "deny", HttpMethod.Patch) {
                            setBody(mapOf("id" to id))
                        }
                    }
                }
                Action("회원 탈퇴", row.str("email").isNotBlank()) {
                    ask("${row.str("email")} 계정 탈퇴 및 삭제") {
                        authorizedRequest("/api/admin/member/withdrawal", HttpMethod.Delete) { parameter("email", row.str("email")) }
                    }
                }
            }
        }
        APPEAL -> if (id > 0) Strip {
            mapOf("unblock" to "승인 · 차단 해제", "reject" to "반려").forEach { (code, title) ->
                Action(title) { ask(title) { authorizedRequest("/api/admin/appeal/$id/$code", HttpMethod.Patch) } }
            }
        }
        REPORT, REVIEWING -> if (id > 0 && row.str("status") in setOf("PENDING", "REVIEWING")) {
            if (row.str("targetType") == "BOARD" && row.num("targetId") > 0) {
                Action("게시글 보기") { source("/board/view?id=${row.num("targetId")}") }
            }
            val wordRequest = row.str("targetType") == "FORBIDDEN_WORD"
            editor(if (wordRequest) "금칙어 신청 처리" else "신고 처리")
            if (editing) Field(note, "검토 메모") { note = it.take(2000) }
            if (editing && wordRequest) {
                val word = row.str("targetId")
                Text("신청 단어 · $word")
                Strip {
                    WordReview.entries.forEach { review ->
                        Action(review.label, word.isNotBlank()) {
                            val memo = note
                            ask("‘$word’ 금칙어 신청 ${review.label}") { reviewRequestedWord(id, review, memo) }
                        }
                    }
                }
            } else if (editing) {
                var until by remember { mutableStateOf("") }
                Field(until, "임시 정지 종료 시각 (YYYY-MM-DD HH:MM)") { until = it }
                Strip {
                    mapOf("REVIEWING" to "검토 중", "REJECTED" to "반려", "NONE" to "처리 완료",
                        "WARNING" to "경고", "CONTENT_DELETE" to (if (row.str("targetType") == "TEMPLATE") "해당 버전 판매 및 공유 종료" else "콘텐츠 삭제"), "TEMPORARY_SUSPEND" to "임시 정지",
                        "PERMANENT_BAN" to "영구 차단").forEach { (code, title) ->
                        val temporary = code == "TEMPORARY_SUSPEND"
                        Action(title, !temporary || Regex("""\d{4}-\d\d-\d\d \d\d:\d\d""").matches(until)) {
                            val data = buildJsonObject {
                                val open = code == "REVIEWING" || code == "REJECTED"
                                put("status", if (open) code else "RESOLVED")
                                put("action", if (open) "NONE" else code)
                                put("reportMemo", note)
                                if (temporary) put("suspendedUntil", until.replace(' ', 'T') + ":00")
                            }
                            ask(if (temporary) "$title ($until)" else title) {
                                authorizedRequest("/api/admin/report/$id", HttpMethod.Patch) { setBody(data.toString()) }
                            }
                        }
                    }
                }
            }
        }
        BUGS -> if (id > 0) {
            row.str("traceId").takeIf(com.kwanwoo.app.core.navigation.traceFormat::matches)?.let { trace ->
                Action("연결된 요청 추적") { go(AdminQuery(OPS, mapOf("trace" to trace))) }
            }
            editor("진행 상태 변경")
            if (editing) {
                var build by remember { mutableStateOf("") }
                var incident by remember { mutableStateOf("") }
                Field(build, "빌드 ID") { build = it.take(64) }
                Field(incident, "장애 번호") { incident = it.filter(Char::isDigit) }
                Field(note, "처리 내역") { note = it.take(500) }
                Strip {
                    mapOf("RECEIVED" to "접수", "INVESTIGATING" to "재현 중", "FIXED" to "수정 완료", "DUPLICATE" to "중복")
                        .forEach { (code, title) ->
                            Action(title) {
                                val data = mapOf("state" to code, "buildId" to build, "incidentId" to incident, "note" to note,
                                    "page" to query.index.toString()).filterValues { it.isNotBlank() }
                                ask(title) { adminForm("/admin/report/bugs/$id", data, requireNotNull(page.auth)) }
                            }
                        }
                }
            }
        }
        WORDS -> if (id > 0 && row.str("status") != "APPROVAL") Strip {
            mapOf("examine" to "검토", "approval" to "승인").forEach { (code, title) ->
                Action(title) { ask(title) {
                    authorizedRequest("/api/admin/forbidden/word/change/$code", HttpMethod.Patch) {
                        setBody(mapOf("idList" to listOf(id)))
                    }
                } }
            }
        }
        FILES -> AdminFile.fromId(row.str("id"))?.let { AdminDownloadButton(api, it, unauthorized) }
        ROOMS -> Action("대화방 열기") { source("/chat/chatRoom?roomId=${row.str("roomId").encoded()}") }
        POSTS, ALL_POSTS -> if (id > 0) Action("게시글 열기") { source("/board/view?id=$id") }
        INCIDENTS, HISTORY, LOGS -> if (id > 0) {
            val log = query.section == LOGS
            if (!log && !row.flag("acknowledged")) Action("장애 확인") { ask("확인 처리") {
                authorizedRequest("/api/admin/system/incidents/$id/acknowledge", HttpMethod.Patch)
            } }
            editor(if (log) "이벤트 상세" else "접속 위치 확인")
            if (editing) panel.Load(id, {
                authorizedGet(if (log) "/api/admin/event-logs/$id" else "/api/admin/system/incidents/$id/location").body<JsonObject>()
            }) { Details(it) }
        }
        OUTBOX, DEAD -> if (id > 0 && (query.section == OUTBOX || row.flag("replayable"))) {
            Action("재발행") { ask("재발행") { replay(query.section, id) } }
        }
        DISK -> if (row.flag("directory")) Action("폴더 열기") {
            val path = (page.data.str("path") + "/" + row.str("name")).trimStart('/')
            go(AdminQuery(DISK, mapOf("root" to page.data.str("root"), "path" to path)))
        }
        else -> Unit
    }
}

@Composable
private fun AdminDownloadButton(api: KwanwooApi, file: AdminFile, unauthorized: () -> Unit) {
    val save = rememberFileSaver()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    TextButton({
        busy = true
        status = null
        scope.launch {
            try {
                save(api.downloadAdminFile(file)) { status = it; busy = false }
            } catch (e: Exception) {
                busy = false
                status = e.requestError("파일을 내려받지 못했습니다.", unauthorized)
            }
        }
    }, enabled = !busy) { Text(if (busy) "준비 중…" else "파일 저장") }
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}
