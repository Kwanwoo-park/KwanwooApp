package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.MobileFeature
import com.kwanwoo.app.core.network.secureStudyUrl
import com.kwanwoo.app.core.network.serverStorage
import com.kwanwoo.app.core.network.studyHost
import com.kwanwoo.app.core.session.webRenewalDelayMs
import com.kwanwoo.app.ui.SiteCallbacks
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

class WebSessionTest {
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
    fun gamesKeepMemberSessionAndRoute() = runTest {
        MockEngine { request ->
            assertEquals("/api/mobile/auth/me", request.url.encodedPath)
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            respond("""{"email":"player@example.invalid","role":"USER"}""", headers = jsonHeaders)
        }.use { engine ->
            assertEquals("test-access", engine.testApi().openWebSession().token)
        }
        var wentBack = false
        var openedLogin = false
        var enteredRooftop = false
        var openedFeed = false
        val callbacks = SiteCallbacks(
            onLoading = {},
            onError = { error(it) },
            onPrompt = { error("Unexpected prompt") },
            onDownload = { error("Unexpected download") },
            onLogin = { openedLogin = true },
            onExternal = { error("Unexpected external navigation") },
            onBack = { wentBack = true },
            onRooftop = { enteredRooftop = true },
            onBoardHome = { openedFeed = true },
        )
        val base = KwanwooApi.BASE_URL
        assertTrue(callbacks.permitsPage(EmbeddedPage.GAMES, "$base/games", false))
        assertFalse(callbacks.permitsPage(EmbeddedPage.GAMES, "$base/playground", true))
        assertTrue(enteredRooftop)
        enteredRooftop = false
        assertFalse(callbacks.permitsPage(EmbeddedPage.ADMIN, "$base/playground", true))
        assertTrue(enteredRooftop)
        assertTrue(callbacks.permitsPage(EmbeddedPage.ROOFTOP, "$base/playground", false))
        assertFalse(callbacks.permitsPage(EmbeddedPage.ROOFTOP, "$base/board/main", true))
        assertTrue(openedFeed)
        assertFalse(callbacks.permitsPage(EmbeddedPage.GAMES, "https://example.invalid/games", false))
        assertFalse(callbacks.permitsPage(EmbeddedPage.GAMES, "$base/admin/administrator", false))
        assertFalse(callbacks.permitsPage(EmbeddedPage.GAMES, "$base/", false))
        assertTrue(wentBack)
        assertFalse(callbacks.permitsPage(EmbeddedPage.GAMES, "$base/member/login?url=/games", true))
        assertTrue(openedLogin)
    }

    @Test
    fun webSessionRenewalStaysOnSameAccount() = runTest {
        val store = MemoryTokens()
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
            val game = api.openWebSession()
            val renewed = api.renewWebSession(game)
            assertEquals("renewed", renewed.token)
            assertEquals(game.version, renewed.version)
            assertEquals("renewed", api.renewWebSession(game).token)
            api.login("second@example.invalid", "example")
            assertEquals(401, assertFailsWith<ApiException> { api.renewWebSession(game) }.statusCode)
            assertEquals("second", store.accessToken())
        }
        assertEquals(1, refreshes)
    }

    @Test
    fun webTokenRenewsBeforeExpiry() {
        val claims = Base64.UrlSafe.encode("""{"exp":1200}""".encodeToByteArray()).trimEnd('=')
        val token = "header.$claims.signature"
        assertEquals(170_000L, webRenewalDelayMs(token, nowSeconds = 1000))
        assertEquals(5_000L, webRenewalDelayMs(token, nowSeconds = 1201))
        assertEquals(60_000L, webRenewalDelayMs("unreadable", nowSeconds = 1000))
    }

    @Test
    fun recommendationsStayOnTheMemberPlayer() {
        val site = KwanwooApi.BASE_URL
        val page = EmbeddedPage.RECOMMENDATION
        assertEquals("recommendedVideo", MobileFeature.RECOMMENDED_VIDEO.key)
        assertTrue(page.authenticated)
        assertTrue(page.permits("$site/recommendation?embedded=true"))
        assertFalse(page.permits("$site/admin/recommendation"))
        assertFalse(page.permits("https://example.invalid/recommendation"))
        assertFalse(page.permits("$site/recommendation/other"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/recommendation"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/recommendation/remove"))
    }

    @Test
    fun downloadsRespectPagePermissions() {
        val site = KwanwooApi.BASE_URL
        val adminFile = "$site/api/admin/files/file_ab-123/download"
        val pdf = "$site/api/portfolio/pdf"
        assertTrue(EmbeddedPage.SIGN_UP.permits("$site/member/register/verify"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/menu"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/report/bugs?page=1"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/account/transactions?days=30&type=TRANSFER&page=1"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/system/incidents?days=30"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/system/incidents?status=4xx&page=1"))
        assertTrue(EmbeddedPage.ADMIN.permits("$site/admin/system/incidents?status=5xx"))
        assertFalse(EmbeddedPage.PORTFOLIO.permits("$site/admin/administrator"))
        assertFalse(EmbeddedPage.ADMIN.permits("https://$studyHost.example.invalid/admin/administrator"))
        assertNull(StudyFile.fromUrl(adminFile, EmbeddedPage.PORTFOLIO))
        assertTrue(requireNotNull(StudyFile.fromUrl(adminFile, EmbeddedPage.ADMIN)).admin)
        assertNull(StudyFile.fromUrl(pdf, EmbeddedPage.SIGN_UP))
        assertEquals(StudyFile.portfolioPdf, StudyFile.fromUrl(pdf, EmbeddedPage.PORTFOLIO))
        assertNull(StudyFile.fromUrl("https://example.invalid/api/portfolio/pdf", EmbeddedPage.PORTFOLIO))
        assertEquals("study.pdf", safeDownloadName("private\\examples/study.pdf", "backup.pdf"))
        assertEquals("backup.pdf", safeDownloadName("..", "backup.pdf"))
    }

    @Test
    fun onlyStudyRedirectsUpgradeToHttps() {
        val secure = secureStudyUrl("http://$studyHost/member/register/verify?next=email%26code")
        assertEquals("/member/register/verify", secure?.encodedPath)
        assertEquals("email&code", secure?.parameters?.get("next"))
        assertTrue(EmbeddedPage.SIGN_UP.permits(requireNotNull(secure).toString()))
        assertNull(secureStudyUrl("http://$studyHost:8080/member/register/verify"))
        assertNull(secureStudyUrl("http://example.invalid/member/register/verify"))
        assertNull(secureStudyUrl("//example.invalid/member/register/verify"))
    }

    @Test
    fun portfolioDownloadRejectsRedirects() = runTest {
        var requests = 0
        MockEngine { request ->
            requests++
            assertEquals("/api/portfolio/pdf", request.url.encodedPath)
            assertNull(request.headers[HttpHeaders.Authorization])
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.invalid/file.pdf"))
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(302, assertFailsWith<ApiException> { api.downloadStudyFile(StudyFile.portfolioPdf) }.statusCode)
        }
        assertEquals(1, requests)
    }
}
