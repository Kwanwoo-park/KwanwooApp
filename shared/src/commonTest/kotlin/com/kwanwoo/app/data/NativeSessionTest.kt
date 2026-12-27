package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.core.network.serverStorage
import com.kwanwoo.app.core.network.studyHost
import com.kwanwoo.app.core.session.tokenExpirySeconds
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.guestAccessible
import com.kwanwoo.app.core.navigation.studyFeature
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class NativeSessionTest {
    @Test
    fun serverAndStorageAlwaysUseTheSameBuildEnvironment() {
        if (SERVER_ENVIRONMENT == "production") {
            assertEquals("https://www.kwanwoo.site", KwanwooApi.BASE_URL)
            assertEquals("mobile", serverStorage("mobile"))
        } else {
            assertTrue(SERVER_ENVIRONMENT in setOf("development", "test"))
            assertNull(secureStudyUrl("https://www.kwanwoo.site/private"))
            assertEquals("mobile-$SERVER_ENVIRONMENT-$studyHost", serverStorage("mobile"))
        }
        assertEquals("https://$studyHost", KwanwooApi.BASE_URL)
        assertEquals(studyHost, secureStudyUrl("/member/detail")?.host)
    }

    @Test
    fun sessionAndGuestRoutesStaySeparate() = runTest {
        MockEngine { request ->
            assertEquals("/api/mobile/auth/me", request.url.encodedPath)
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            respond("""{"email":"player@example.invalid","role":"USER"}""", headers = jsonHeaders)
        }.use { engine ->
            assertEquals("USER", engine.testApi().me().role)
        }
        val base = KwanwooApi.BASE_URL
        assertNull(studyFeature("$base/games", false))
        assertTrue(FeatureRoute.Register.guestAccessible())
        assertTrue(FeatureRoute.Demo.guestAccessible())
        assertNull(studyFeature("$base/portfolio/", false))
        assertNull(studyFeature("$base/book-reviews", true))
        assertFalse(FeatureRoute.Roof().guestAccessible())
        assertTrue(studyFeature("$base/playground", false) is FeatureRoute.Roof)
        assertNull(studyFeature("https://example.invalid/playground", false))
        assertNull(studyFeature("$base/admin/administrator", false))
        assertNull(studyFeature("$base/", false))
        assertNull(studyFeature("$base/member/login?url=/playground", false))
    }

    @Test
    fun nativeSessionRenewalStaysOnSameAccount() = runTest {
        val claims = Base64.UrlSafe.encode("""{"exp":1}""".encodeToByteArray()).trimEnd('=')
        val store = MemoryTokens("header.$claims.signature")
        var refreshes = 0
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"email":"first@example.invalid"}""", headers = jsonHeaders)
                "/api/mobile/auth/refresh" -> {
                    refreshes++
                    assertEquals("""{"refreshToken":"test-refresh"}""", request.body.toByteArray().decodeToString())
                    respond("""{"result":1,"accessToken":"renewed","refreshToken":"rotated"}""", headers = jsonHeaders)
                }
                "/api/mobile/auth/login" -> respond(
                    """{"result":1,"accessToken":"second","refreshToken":"second-refresh","member":{"email":"second@example.invalid"}}""",
                    headers = jsonHeaders,
                )
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi(store)
            val previous = api.sessionRevision()
            api.me()
            assertEquals("renewed", store.accessToken())
            assertEquals(previous, api.sessionRevision())
            api.me()
            api.login("second@example.invalid", "example")
            assertFalse(api.inSession(previous) { error("Previous account should be detached") })
            assertEquals("second", store.accessToken())
        }
        assertEquals(1, refreshes)
    }

    @Test
    fun tokenExpiryIsReadForNativeSessionRenewal() {
        val claims = Base64.UrlSafe.encode("""{"exp":1200}""".encodeToByteArray()).trimEnd('=')
        val token = "header.$claims.signature"
        assertEquals(1200L, tokenExpirySeconds(token))
        assertNull(tokenExpirySeconds("unreadable"))
    }

    @Test
    fun recommendationsStayOnTheMemberPlayer() {
        val site = KwanwooApi.BASE_URL
        assertEquals("recommendedVideo", MobileFeature.RECOMMENDED_VIDEO.key)
        assertFalse(FeatureRoute.Videos().guestAccessible())
        assertTrue(studyFeature("$site/recommendation?id=2", false) is FeatureRoute.Videos)
        assertNull(studyFeature("$site/admin/recommendation", false))
        assertNull(studyFeature("https://example.invalid/recommendation?id=2", false))
        assertNull(studyFeature("$site/recommendation/other?id=2", false))
        assertNull(studyFeature("$site/admin/recommendation/remove", true))
    }

    @Test
    fun downloadsAcceptOnlyAdminFileIds() {
        assertFalse(FeatureRoute.Admin().guestAccessible())
        assertNull(studyFeature("https://$studyHost.example.invalid/admin/administrator", true))
        assertEquals("/api/admin/files/file_ab-123/download", AdminFile.fromId("file_ab-123")?.path)
        assertNull(AdminFile.fromId("wrong%2Fname"))
        assertNull(AdminFile.fromId("../file"))
        assertNull(AdminFile.fromId("https://example.invalid/file"))
        assertEquals("study.pdf", safeDownloadName("private\\examples/study.pdf", "backup.pdf"))
        assertEquals("backup.pdf", safeDownloadName("..", "backup.pdf"))
    }

    @Test
    fun onlyStudyRedirectsUpgradeToHttps() {
        val secure = secureStudyUrl("http://$studyHost/member/register/verify?next=email%26code")
        assertEquals("/member/register/verify", secure?.encodedPath)
        assertEquals("email&code", secure?.parameters?.get("next"))
        assertEquals("https", secure?.protocol?.name)
        assertNull(secureStudyUrl("http://$studyHost:8080/member/register/verify"))
        assertNull(secureStudyUrl("http://example.invalid/member/register/verify"))
        assertNull(secureStudyUrl("//example.invalid/member/register/verify"))
    }

    @Test
    fun adminDownloadRejectsRedirects() = runTest {
        val file = requireNotNull(AdminFile.fromId("file-1"))
        val requests = mutableListOf<String>()
        MockEngine { request ->
            val path = request.url.encodedPath
            requests += path
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            when (path) {
                "/api/mobile/auth/me" -> respond("""{"email":"admin@example.invalid","role":"ADMIN"}""", headers = jsonHeaders)
                file.path -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.invalid/file.pdf"))
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(302, assertFailsWith<ApiException> { api.downloadAdminFile(file) }.statusCode)
        }
        assertEquals(listOf("/api/mobile/auth/me", file.path), requests)
    }

    @Test
    fun recentAdminLoginIsRequiredWithoutRefreshingOrDroppingTheSession() = runTest {
        val file = requireNotNull(AdminFile.fromId("file-1"))
        val tokens = MemoryTokens()
        val message = "이 작업은 관리자 로그인 후 10분 이내에만 가능합니다. 로그아웃 후 다시 로그인해 주세요."
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"role":"ADMIN"}""", headers = jsonHeaders)
                file.path -> respond("""{"result":-1,"code":"ADMIN_RELOGIN_REQUIRED","message":"$message"}""",
                    HttpStatusCode.Forbidden, jsonHeaders)
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val error = assertFailsWith<ApiException> { engine.testApi(tokens).downloadAdminFile(file) }
            assertEquals(403, error.statusCode)
            assertEquals("ADMIN_RELOGIN_REQUIRED", error.code)
            assertEquals(message, error.message)
            assertEquals("test-access", tokens.accessToken())
            assertEquals(2, engine.requestHistory.size)
        }
    }

    @Test
    fun nonAdminsCannotStartDownloads() = runTest {
        MockEngine { request ->
            assertEquals("/api/mobile/auth/me", request.url.encodedPath)
            respond("""{"email":"player@example.invalid","role":"USER"}""", headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            val file = requireNotNull(AdminFile.fromId("file-1"))
            assertEquals(403, assertFailsWith<ApiException> { api.downloadAdminFile(file) }.statusCode)
        }
    }
}
