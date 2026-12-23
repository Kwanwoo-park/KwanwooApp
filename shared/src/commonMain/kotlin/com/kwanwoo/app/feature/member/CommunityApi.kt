package com.kwanwoo.app.feature.member

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.nextPageIndex
import com.kwanwoo.app.feature.auth.EmailVerificationSession
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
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
        if (page.following.isEmpty()) return false
        cursor = nextPageIndex(cursor, page.nextCursor) ?: return false
    }
}

@Serializable
private data class FollowResponse(val result: Long, val following: Boolean? = null, val message: String? = null)

internal suspend fun KwanwooApi.setFollowing(email: String, following: Boolean): Boolean {
    val confirmed = authorizedRequest("/api/follow", if (following) HttpMethod.Post else HttpMethod.Delete) {
        setBody(FollowRequest(email))
    }.body<FollowResponse>()
    if (confirmed.result <= 0) throw ApiException(confirmed.message ?: "팔로우 상태를 변경하지 못했습니다", result = confirmed.result)
    return confirmed.following ?: following
}

@Serializable
internal enum class ReportTargetType(val label: String) {
    MEMBER("회원"), BOARD("게시글"), TEMPLATE("템플릿"), COMMENT("댓글"), CHAT_MESSAGE("채팅 메시지"), FORBIDDEN_WORD("금칙어 신청"),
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
private data class BugReportRequest(val title: String, val screen: String?, val description: String, val traceId: String? = null)

internal suspend fun KwanwooApi.sendBugReport(title: String, screen: String, description: String, traceId: String? = null) {
    val report = BugReportRequest(title.trim(), screen.trim().ifEmpty { null }, description.trim(), traceId)
    if (report.title.isEmpty() || report.description.isEmpty()) throw ApiException("제목과 상세 내용을 입력해 주세요.")
    if (!supports(MobileFeature.BUG_REPORTS)) throw ApiException("현재 서버에서 버그 신고를 지원하지 않습니다.")
    try {
        val response = authorizedPost("/api/bug-reports", report)
        if (response.status != HttpStatusCode.NoContent) throw ApiException("신고 접수를 확인할 수 없습니다.")
    } catch (error: ApiException) {
        if (error.statusCode == 404) markUnsupported(MobileFeature.BUG_REPORTS)
        throw error
    }
}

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
    val action: String? = null,
    val registerTime: String = "",
)

@Serializable
internal data class ReportPage(val list: List<RemoteReport>, val page: Int, val totalPages: Int)

internal fun validRequestedWord(word: String): Boolean =
    word.isNotBlank() && word.length <= 100 && word.none { it.isISOControl() }

internal suspend fun KwanwooApi.createReport(draft: ReportDraft) {
    if (draft.targetType == ReportTargetType.FORBIDDEN_WORD) {
        require(validRequestedWord(draft.targetId))
        require(draft.description.isNotBlank() && draft.description.length <= 1000)
        require(draft.reason != ReportReason.ETC || !draft.reasonDetail.isNullOrBlank())
    }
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
    val targetType: ReportTargetType? = null,
    val reportReason: ReportReason? = null,
    val reportDescription: String? = null,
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
    val title: String, val content: String, val email: String, val verificationToken: String,
)

@Serializable
private data class AppealEmailRequest(val email: String, val code: String? = null)

@Serializable
internal data class AppealVerification(
    val verificationToken: String, val message: String? = null, val appeals: List<RemoteAppeal>? = null,
)

@Serializable
internal data class AppealSubmission(val result: Long, val message: String? = null, val appeal: RemoteAppeal? = null)

@Serializable
internal data class AppealCodeReceipt(
    val result: Long,
    val message: String? = null,
    val expiresInSeconds: Long = 300,
)

internal suspend fun KwanwooApi.loadAppealContext(): AppealContext = authorizedGet("/api/appeal/context").body()

private const val EMAIL_LOCAL_ATOM = """[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+"""
private const val EMAIL_DOMAIN_LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"
private val emailLocalPart = Regex("""$EMAIL_LOCAL_ATOM(?:\.$EMAIL_LOCAL_ATOM)*""")
private val emailDomain = Regex("""$EMAIL_DOMAIN_LABEL(?:\.$EMAIL_DOMAIN_LABEL)*""")

internal fun isValidAppealEmail(email: String): Boolean {
    val local = email.substringBefore('@')
    val domain = email.substringAfter('@', "")
    return email.length <= 254 && local.length <= 64 &&
        emailLocalPart.matches(local) && emailDomain.matches(domain)
}

internal class GuestAppeal(api: KwanwooApi) {
    private val verification = EmailVerificationSession(api)

    suspend fun sendCode(email: String): AppealCodeReceipt =
        verification.post("/api/appeal/verification/send") { setBody(AppealEmailRequest(email)) }.body()

    suspend fun verify(email: String, code: String): AppealVerification =
        verification.post("/api/appeal/verification/verify") { setBody(AppealEmailRequest(email, code)) }
            .body()

    suspend fun submit(draft: AppealDraft): AppealSubmission =
        verification.post("/api/appeal") { setBody(draft) }.body()
}
