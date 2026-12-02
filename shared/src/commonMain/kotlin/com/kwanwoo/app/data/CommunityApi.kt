package com.kwanwoo.app.data

import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable

internal enum class FollowListType(val endpoint: String, val label: String) {
    FOLLOWERS("follower", "팔로워"),
    FOLLOWING("following", "팔로잉"),
}

@Serializable
internal data class FollowRelation(val id: Long, val follower: RemoteMember, val following: RemoteMember)

@Serializable
internal data class FollowPage(
    val follower: List<FollowRelation> = emptyList(),
    val following: List<FollowRelation> = emptyList(),
    val follow: Map<String, Boolean> = emptyMap(),
    val nextCursor: Int = 0,
    val totalCount: Long = 0,
)

@Serializable
private data class FollowRequest(val email: String)

internal suspend fun KwanwooApi.loadFollowing(email: String, type: FollowListType, page: Int, limit: Int = 25): FollowPage =
    authorizedRequest("/api/follow/${type.endpoint}") {
        parameter("email", email)
        parameter("cursor", page)
        parameter("limit", limit)
    }.body()

internal suspend fun KwanwooApi.followsMember(viewer: String, target: String): Boolean {
    var cursor = 0
    while (true) {
        val page = loadFollowing(viewer, FollowListType.FOLLOWING, cursor, limit = 100)
        if (page.following.any { it.following.email.equals(target, ignoreCase = true) }) return true
        val next = page.nextCursor - 1
        if (next <= cursor || page.following.isEmpty()) return false
        cursor = next
    }
}

internal suspend fun KwanwooApi.setFollowing(email: String, following: Boolean) {
    authorizedRequest("/api/follow", if (following) HttpMethod.Post else HttpMethod.Delete) {
        setBody(FollowRequest(email))
    }
}

@Serializable
internal enum class ReportTargetType(val label: String) {
    MEMBER("회원"), BOARD("게시글"), COMMENT("댓글"), CHAT_MESSAGE("채팅 메시지"),
}

@Serializable
internal enum class ReportReason(val label: String) {
    SPAM("스팸·광고"), ABUSE("욕설·괴롭힘"), HATE("혐오 표현"), SEXUAL("성적 콘텐츠"),
    FRAUD("사기"), PERSONAL_INFO("개인정보 노출"), COPYRIGHT("저작권 침해"), ETC("기타"),
}

internal data class ReportTarget(val type: ReportTargetType, val id: String, val preview: String)

@Serializable
internal data class ReportDraft(
    val targetType: ReportTargetType,
    val targetId: String,
    val reason: ReportReason,
    val reasonDetail: String?,
    val description: String,
    val snapshot: String?,
)

@Serializable
internal data class RemoteReport(
    val id: Long,
    val status: String,
    val targetType: ReportTargetType,
    val targetId: String = "",
    val reason: ReportReason,
    val reasonDetail: String? = null,
    val description: String = "",
    val snapshot: String? = null,
    val reportMemo: String? = null,
    val registerTime: String = "",
)

@Serializable
internal data class ReportPage(val list: List<RemoteReport>, val page: Int, val totalPages: Int)

internal suspend fun KwanwooApi.createReport(draft: ReportDraft) {
    authorizedPost("/api/report", draft)
}

internal suspend fun KwanwooApi.loadReports(page: Int): ReportPage =
    authorizedRequest("/api/report/my") { parameter("page", page) }.body()

internal suspend fun KwanwooApi.cancelReport(id: Long) {
    authorizedRequest("/api/report/$id/cancel", HttpMethod.Patch)
}

@Serializable
internal data class AppealSanction(
    val sanctionId: Long,
    val reportId: Long,
    val sanctionType: String = "",
    val sanctionReason: String? = null,
    val startedAt: String = "",
    val expiredAt: String? = null,
)

@Serializable
internal data class RemoteAppeal(
    val id: Long, val title: String, val content: String, val status: String,
    val registerTime: String = "",
)

@Serializable
internal data class AppealContext(
    val memberEmail: String, val sanctions: List<AppealSanction>, val appeals: List<RemoteAppeal>,
)

@Serializable
internal data class AppealDraft(
    val title: String, val content: String,
    val sanctionId: Long? = null, val email: String? = null, val verificationToken: String? = null,
)

@Serializable
private data class AppealEmailRequest(val email: String, val code: String? = null)

@Serializable
private data class AppealVerification(val verificationToken: String)

internal suspend fun KwanwooApi.loadAppealContext(): AppealContext = authorizedGet("/api/appeal/context").body()

internal suspend fun KwanwooApi.submitAppeal(draft: AppealDraft) {
    authorizedPost("/api/appeal", draft)
}

internal class GuestAppeal(private val api: KwanwooApi) {
    private var sessionCookie: String? = null

    suspend fun sendCode(email: String): ResultResponse =
        verificationRequest("send", AppealEmailRequest(email)).body()

    suspend fun verify(email: String, code: String): String =
        verificationRequest("verify", AppealEmailRequest(email, code)).body<AppealVerification>().verificationToken

    suspend fun submit(draft: AppealDraft) {
        api.publicRequest("/api/appeal", HttpMethod.Post) {
            sessionCookie?.let { header(HttpHeaders.Cookie, it) }
            setBody(draft)
        }
    }

    private suspend fun verificationRequest(action: String, request: AppealEmailRequest): HttpResponse {
        val response = api.publicRequest("/api/appeal/verification/$action", HttpMethod.Post) {
            sessionCookie?.let { header(HttpHeaders.Cookie, it) }
            setBody(request)
        }
        response.headers.getAll(HttpHeaders.SetCookie)
            ?.firstOrNull { it.startsWith("JSESSIONID=") }
            ?.let { sessionCookie = it.substringBefore(';') }
        return response
    }
}
