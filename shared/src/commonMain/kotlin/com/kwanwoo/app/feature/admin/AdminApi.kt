package com.kwanwoo.app.feature.admin

import com.kwanwoo.app.core.navigation.traceFormat
import com.kwanwoo.app.core.network.ActionToken
import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.actionToken
import com.kwanwoo.app.core.network.flag
import com.kwanwoo.app.core.network.list
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.secureRedirect
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.data.KwanwooApi
import io.ktor.client.call.body
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.http.*
import kotlinx.io.Source
import kotlinx.serialization.json.*

internal enum class Section(val title: String, val path: String, val group: String = "대시보드") {
    STATUS("시스템 현황", "/api/admin/system/status"),
    OPS("운영 도구", "/admin/operations", "운영 도구"),
    AUDIT("서비스 점검", "/admin/service-review", "서비스 점검"),
    INCIDENTS("미확인 장애", "/api/admin/system/incidents"),
    HISTORY("장애 이력", "/admin/system/incidents"),
    SESSIONS("로그인 세션", "/api/admin/token/sessions"),
    LOGIN_STATS("로그인 보안", "/admin/login-security", "보안"),
    RECOVERY("인증 앱 · 복구 코드", "/api/admin/recovery-codes", "보안"),
    FILES("파일 보관소", "/api/admin/files"),
    LEDGER("계좌 거래", "/admin/account/transactions"),
    PEOPLE("회원 관리", "/admin/memberCheck", "회원·콘텐츠"),
    ONLINE("접속 회원", "/api/admin/member/online", "회원·콘텐츠"),
    NEW("신규 회원", "/api/admin/member/new", "회원·콘텐츠"),
    ALL_POSTS("전체 게시글", "/board/all", "회원·콘텐츠"),
    POSTS("새 글", "/api/admin/board/new", "회원·콘텐츠"),
    ROOMS("채팅방", "/api/admin/chat/rooms", "회원·콘텐츠"),
    ACTIVE("최근 대화", "/api/admin/chat/active", "회원·콘텐츠"),
    BLOCK("IP · 이메일 차단", "/admin/ip-blocks", "회원·콘텐츠"),
    REPORT("신고 접수", "/api/admin/report/pending", "신고·제재"),
    REVIEWING("검토 중", "/api/admin/report/reviewing", "신고·제재"),
    RESOLVED("처리 내역", "/api/admin/report/history", "신고·제재"),
    APPEAL("상소 심사", "/api/admin/appeal", "신고·제재"),
    APPEAL_LOG("상소 이력", "/api/admin/appeal", "신고·제재"),
    BUGS("버그 신고", "/admin/report/bugs", "신고·제재"),
    WORDS("금칙어", "/admin/forbidden/word/list", "신고·제재"),
    PROCESS("프로세스", "/api/admin/system/processes", "인프라"),
    DISK("디스크", "/api/admin/system/disk", "인프라"),
    REDIS("Redis", "/api/admin/redis/overview", "인프라"),
    CACHE_STATS("기능별 캐시", "/api/admin/redis/features", "인프라"),
    LOGS("연동 로그", "/api/admin/event-logs", "인프라"),
    KAFKA("Kafka", "/api/admin/kafka/overview", "인프라"),
    KAFKA_ACTIVITY("활동 통계 · 복구", "/api/admin/kafka/activity", "인프라"),
    DEAD("수신 실패", "/api/admin/kafka/dead-letters", "인프라"),
    OUTBOX("발행 실패", "/api/admin/kafka/outbox-failures", "인프라");

    companion object {
        fun initial(path: String) = when (val route = path.substringBefore('?').substringBefore('#')) {
            "/admin/forbidden/word/apply" -> WORDS
            "/admin/report" -> REPORT
            "/admin/report/process" -> REVIEWING
            "/admin/report/history" -> RESOLVED
            "/admin/appeal" -> APPEAL
            "/admin/login-sessions" -> SESSIONS
            "/admin/recovery-codes" -> RECOVERY
            "/admin/redis" -> REDIS
            "/admin/files" -> FILES
            "/admin/event-logs" -> LOGS
            "/admin/kafka" -> KAFKA
            else -> entries.firstOrNull { it.path == route } ?: STATUS
        }
    }
}

internal data class AdminQuery(
    val section: Section, val filters: Map<String, String> = emptyMap(), val cursors: List<String> = emptyList(),
) {
    companion object {
        fun initial(path: String): AdminQuery {
            val section = Section.initial(path)
            val params = io.ktor.http.parseQueryString(path.substringAfter('?', "").substringBefore('#'))
            return AdminQuery(section, buildMap {
                if (section == Section.REPORT || section == Section.REVIEWING) {
                    params.getAll("reportId")?.singleOrNull()?.toLongOrNull()?.takeIf { it > 0 }?.let { put("reportId", "$it") }
                }
                if (section == Section.OPS) {
                    params.getAll("trace")?.singleOrNull()?.takeIf(traceFormat::matches)?.let { put("trace", it) }
                }
                if (section == Section.HISTORY) params["id"]?.toLongOrNull()?.takeIf { it > 0 }?.let { put("id", "$it") }
                if (section == Section.LOGS && params["broker"] in setOf("REDIS", "KAFKA")) put("broker", params["broker"]!!)
            })
        }
    }
    val index get() = cursors.size
    fun params() = buildMap {
        putAll(filters.filterValues(String::isNotEmpty))
        if (section.path.startsWith("/admin/")) put("native", "1")
        if (section == Section.APPEAL_LOG && filters["status"].isNullOrEmpty()) put("history", "true")
        when (section) {
            Section.LOGIN_STATS, Section.RECOVERY, Section.CACHE_STATS, Section.KAFKA_ACTIVITY -> Unit
            Section.LOGS, Section.DEAD, Section.OUTBOX -> cursors.lastOrNull()?.let { put("beforeId", it) }
            else -> put("page", index.toString())
        }
    }
}

internal class AdminPage(val data: JsonObject, val auth: ActionToken?) {
    val key = listOf("list", "entries", "content", "rooms").firstOrNull { data[it] is JsonArray }
    val rows = key?.let { data.list(it) }.orEmpty()
    val summary = JsonObject(data - setOfNotNull(key, "pageable", "sort", "paging", "result", "roots",
        "previousBlocks", "connection", "topics", "consumerGroups"))
    fun next(index: Int): String? {
        val cursor = data.str("nextBeforeId").ifBlank { data.str("nextCursor") }
        if (cursor.isNotBlank()) return cursor
        val more = data.flag("hasNext") || data.num("totalPages") > index + 1 ||
            data.num("pageSize") > 0 && data.num("totalCount") > (index + 1) * data.num("pageSize")
        return if (more) (index + 1).toString() else null
    }
}

internal suspend fun KwanwooApi.adminPage(query: AdminQuery): AdminPage {
    if (query.section == Section.ALL_POSTS) return adminBoards(query.index)
    if (query.section == Section.REPORT || query.section == Section.REVIEWING) {
        query.filters["reportId"]?.toLongOrNull()?.takeIf { it > 0 }?.let { id ->
            val report = authorizedGet("/api/admin/report/$id").body<JsonObject>()["report"] as? JsonObject
            if (report == null || report.num("id") != id) throw ApiException("신고 내용을 확인할 수 없습니다.")
            return AdminPage(buildJsonObject { put("list", JsonArray(listOf(report))) }, null)
        }
    }
    val response = authorizedGet(query.section.path, query.params())
    val obj = response.body<JsonObject>()
    val cookie = when (query.section) {
        Section.BLOCK -> "ADMIN-IP-BLOCK-CSRF"
        Section.BUGS -> "ADMIN-BUG-CSRF"
        else -> null
    }
    val token = cookie?.let { response.actionToken(it, obj.str("token")) }
    val data = if (query.section == Section.DISK) obj.getValue("disk").jsonObject else obj
    return AdminPage(JsonObject(data - "token"), token)
}

internal suspend fun KwanwooApi.adminForm(path: String, fields: Map<String, String>, csrf: ActionToken) {
    require(path == "/admin/ip-blocks" || path == "/admin/ip-blocks/email" || path.matches(Regex("/admin/report/bugs/[0-9]+")))
    val body = FormDataContent(Parameters.build { fields.forEach { (key, value) -> append(key, value) } })
    val response = readMemberPage(path) {
        method = HttpMethod.Post
        csrf.applyTo(this)
        contentType(body.contentType)
        setBody(body)
    }
    val expected = if (path.startsWith("/admin/ip-blocks")) "/admin/ip-blocks" else "/admin/report/bugs"
    if (response.secureRedirect()?.encodedPath != expected) throw ApiException("변경 결과를 확인할 수 없습니다.")
}

internal suspend fun KwanwooApi.replay(section: Section, id: Long) {
    require(id > 0 && (section == Section.DEAD || section == Section.OUTBOX))
    requestReplay("${section.path}/$id/replay")
}

internal suspend fun KwanwooApi.replayActivity() = requestReplay("${Section.KAFKA_ACTIVITY.path}/replay")

private suspend fun KwanwooApi.requestReplay(path: String) {
    val response = authorizedGet("/api/admin/kafka/csrf")
    val token = response.actionToken("KAFKA-ADMIN-CSRF", response.body<JsonObject>().str("token"))
    authorizedRequest(path, HttpMethod.Post) { token.applyTo(this) }
}

internal suspend fun KwanwooApi.uploadAdminFile(name: String, size: Long, input: Source) {
    val response = authorizedGet("/api/admin/files/csrf")
    val config = response.body<JsonObject>()
    val token = response.actionToken("ADMIN-FILES-CSRF", config.str("token"))
    require(size in 1..config.num("maxFileSize") && name.isNotBlank() &&
        name.none { it.isISOControl() || it in "/\\\"" })
    val multipart = MultiPartFormDataContent(formData {
        append("file", InputProvider(size) { input }, Headers.build {
            append(HttpHeaders.ContentType, "application/octet-stream")
            append(HttpHeaders.ContentDisposition, "filename=\"$name\"")
        })
    })
    authorizedRequest("/api/admin/files", HttpMethod.Post) {
        token.applyTo(this)
        contentType(multipart.contentType)
        setBody(multipart)
    }
}
