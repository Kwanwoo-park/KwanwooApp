package com.kwanwoo.app.feature.member

import com.kwanwoo.app.core.storage.PhotoAttachment
import com.kwanwoo.app.core.storage.uploadPhotos
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.ResultResponse
import com.kwanwoo.app.feature.auth.EmailVerificationSession
import io.ktor.client.call.body
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable

@Serializable
private data class MemberPhone(val email: String, val phone: String, val birth: String)

@Serializable
private data class MemberPassword(val password: String, val email: String? = null, val verificationToken: String? = null)

@Serializable
private data class VerificationCode(val code: String)

internal suspend fun KwanwooApi.changeProfilePhoto(photo: PhotoAttachment) {
    uploadPhotos("/api/member/detail/action", listOf(photo), method = HttpMethod.Patch)
}

internal suspend fun KwanwooApi.completeContactInfo(phone: String, birth: String) {
    val identity = me()
    authorizedRequest("/api/member/updatePhone", HttpMethod.Patch) {
        setBody(MemberPhone(identity.email, phone, birth))
    }
}

internal suspend fun KwanwooApi.sendPasswordCode(): ResultResponse =
    authorizedRequest("/api/member/password-verification/send", HttpMethod.Post).body()

internal suspend fun KwanwooApi.verifyPasswordCode(code: String): ResultResponse =
    authorizedPost("/api/member/password-verification/verify", VerificationCode(code)).body()

internal suspend fun KwanwooApi.changePassword(password: String) {
    endSession("/api/member/updatePassword/authenticated", HttpMethod.Patch) {
        setBody(MemberPassword(password))
    }
}

internal suspend fun KwanwooApi.withdrawMembership() {
    endSession("/api/member/withdrawal", HttpMethod.Delete)
}

@Serializable
private data class RecoveryMember(val member: RemoteMember)

internal suspend fun KwanwooApi.findMemberEmail(birth: String, phone: String): String =
    publicRequest("/api/member/find/info", HttpMethod.Get) {
        parameter("birth", birth)
        parameter("phone", phone)
    }.body<RecoveryMember>().member.email

@Serializable
private data class RecoveryMailRequest(val email: String, val code: String? = null)

@Serializable
internal data class MailVerification(
    val verificationToken: String? = null,
    val expiresInSeconds: Long = 300,
    val resendAfterSeconds: Long = 60,
)

internal class PasswordRecovery(private val api: KwanwooApi) {
    private val verification = EmailVerificationSession(api)

    suspend fun send(email: String): MailVerification =
        verification.post("/api/mail/confirm") { setBody(RecoveryMailRequest(email)) }.body()

    suspend fun verify(email: String, code: String): MailVerification =
        verification.post("/api/mail/verify") { setBody(RecoveryMailRequest(email, code)) }.body()

    suspend fun change(email: String, password: String, proof: String) {
        api.publicRequest("/api/member/updatePassword", HttpMethod.Patch) {
            setBody(MemberPassword(password, email, proof))
        }
    }
}

@Serializable
internal enum class ForbiddenStatus(val label: String) {
    PROPOSAL("신청"), EXAMINE("검토"), APPROVAL("승인"),
}

@Serializable
internal enum class ForbiddenRisk(val label: String) {
    HIGH("높음"), MIDDLE("보통"), LOW("낮음"),
}

@Serializable
internal data class ForbiddenWord(val id: Long, val word: String, val risk: ForbiddenRisk, val status: ForbiddenStatus)

@Serializable
private data class ForbiddenWords(val list: List<ForbiddenWord>)

@Serializable
private data class ForbiddenProposal(val word: String, val risk: ForbiddenRisk)

internal suspend fun KwanwooApi.loadForbiddenWords(status: ForbiddenStatus, query: String): List<ForbiddenWord> =
    authorizedRequest(
        if (query.isBlank()) "/api/forbidden/word/${status.name.lowercase()}" else "/api/forbidden/word/search",
    ) { if (query.isNotBlank()) parameter("word", query) }.body<ForbiddenWords>().list

internal suspend fun KwanwooApi.proposeForbiddenWord(word: String, risk: ForbiddenRisk) {
    authorizedPost("/api/forbidden/word/apply", ForbiddenProposal(word, risk))
}
