package com.kwanwoo.app.feature.member

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.htmlOptions
import com.kwanwoo.app.core.network.loadMemberPage
import com.kwanwoo.app.core.network.mobileRead
import com.kwanwoo.app.core.network.secureRedirect
import com.kwanwoo.app.core.network.textFrom
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.MemberSearchHit
import com.kwanwoo.app.data.RemoteMember
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable

@Serializable
internal data class ProfileInfo(
    val followers: Long, val following: Long, val canTransfer: Boolean,
    val id: Long? = null, val acceptsSupport: Boolean? = null,
) {
    fun supportRecipient(member: RemoteMember, viewer: RemoteMember): Long? {
        // Comments and chat may only supply an email. Older servers omit both support fields.
        val recipient = id ?: member.id
        if (recipient <= 0 || recipient == viewer.id || member.email == viewer.email) return null
        if (member.id > 0 && member.id != recipient) return null
        return recipient.takeIf { acceptsSupport ?: member.acceptsSupport }
    }
}

private val followersLabel = Regex("""<label\b[^>]*\bid=["']follower_label["'][^>]*>\s*(\d+)\s*</label>""", htmlOptions)
private val followingLabel = Regex("""<label\b[^>]*\bid=["']following_label["'][^>]*>\s*(\d+)\s*</label>""", htmlOptions)
private val transferButton = Regex("""<a\b[^>]*\bid=["']memberTransferBtn["'][^>]*>""", htmlOptions)
private val supportLink = Regex("""<a\b[^>]*\shref=["']/account/payments\?support=(\d+)["']""", htmlOptions)
private val profileOwner = Regex("""<div\b(?=[^>]*\sid=["']studio-profile-card["'])[^>]*\sdata-owner=["'](\d+)["']""", htmlOptions)
private val profileEmail = Regex("""<div\b[^>]*\sdata-member-email=["']([^"']+)["']""", htmlOptions)
private val profileImage = Regex("""<img\b(?=[^>]*\sid=["']profile["'])[^>]*\ssrc=["']([^"']+)["']""", htmlOptions)

// Search is ID-only. The authorized detail page supplies the target for email-based board and chat APIs.
internal suspend fun KwanwooApi.resolveMember(hit: MemberSearchHit, viewer: RemoteMember): RemoteMember {
    if (hit.id <= 0) throw ApiException("현재 볼 수 없는 프로필입니다")
    if (hit.id == viewer.id) return viewer
    val response = loadMemberPage("/member/search/detail") { parameter("id", hit.id) }
    if (response.secureRedirect()?.encodedPath == "/member/login") throw ApiException("로그인이 필요합니다", 401)
    val html = response.bodyAsText()
    val email = profileEmail.textFrom(html)
    if (response.status.value != 200 || profileOwner.textFrom(html).toLongOrNull() != hit.id ||
        email.isBlank() || email == viewer.email) {
        throw ApiException("현재 볼 수 없는 프로필입니다")
    }
    return RemoteMember(id = hit.id, name = hit.name, email = email, profile = hit.profile.ifBlank { profileImage.textFrom(html) },
        acceptsSupport = supportLink.textFrom(html).toLongOrNull() == hit.id)
}

internal suspend fun KwanwooApi.loadProfileInfo(email: String, own: Boolean): ProfileInfo {
    val parameters = if (own) emptyMap() else mapOf("email" to email)
    mobileRead<ProfileInfo>(MobileFeature.PROFILE, "/api/mobile/profile", parameters)?.let { return it }
    val path = if (own) "/member/detail" else "/member/search/detail"
    val response = loadMemberPage(path) { parameter("email", email) }
    if (response.secureRedirect()?.encodedPath == "/member/login") throw ApiException("로그인이 필요합니다", 401)
    val html = response.bodyAsText()
    val followers = followersLabel.textFrom(html).toLongOrNull()
    val following = followingLabel.textFrom(html).toLongOrNull()
    if (followers == null || following == null) throw ApiException("프로필 정보를 불러오지 못했습니다")
    val id = if (own) null else profileOwner.textFrom(html).toLongOrNull()
    return ProfileInfo(followers, following, !own && transferButton.containsMatchIn(html),
        id = id, acceptsSupport = id?.let { supportLink.textFrom(html).toLongOrNull() == it })
}
