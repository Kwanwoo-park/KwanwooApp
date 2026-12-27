package com.kwanwoo.app.feature.member

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.core.network.profileImageUrl
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.MemberContact
import com.kwanwoo.app.data.MemoryTokens
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.parseMemberContact
import com.kwanwoo.app.data.testApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MemberFeaturesTest {
    @Test
    fun recoveryReadsOnlyEmailAndContactChangesUseTheSignedInAccount() = runTest {
        MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/member/find/info" -> {
                    assertNull(request.headers[HttpHeaders.Authorization])
                    assertEquals("1998-03-14", request.url.parameters["birth"])
                    respond("""{"result":10,"member":{"email":"found@example.test"}}""", headers = jsonHeaders)
                }
                "/api/mobile/auth/me" -> respond("""{"id":3,"email":"signed-in@example.test"}""", headers = jsonHeaders)
                "/api/member/updatePhone" -> {
                    assertEquals(HttpMethod.Patch, request.method)
                    assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
                    val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                    assertEquals("signed-in@example.test", body.getValue("email").jsonPrimitive.content)
                    assertEquals("1998-03-14", body.getValue("birth").jsonPrimitive.content)
                    assertEquals("01000000000", body.getValue("phone").jsonPrimitive.content)
                    respond("""{"result":10}""", headers = jsonHeaders)
                }
                else -> error("Unexpected request")
            }
        }.use { engine ->
            val api = engine.testApi()
            assertEquals("found@example.test", api.findMemberEmail("1998-03-14", "01000000000"))
            api.completeContactInfo("01000000000", "1998-03-14")
        }
    }

    @Test
    fun followEntryHonorsConfirmedStateAndSupportsLegacyReplies() = runTest {
        val methods = mutableListOf<HttpMethod>()
        val refreshed = mutableListOf<String>()
        val email = "author@example.test"
        MockEngine { request ->
            assertEquals("/api/follow", request.url.encodedPath)
            assertEquals("""{"email":"$email"}""", request.body.toByteArray().decodeToString())
            methods += request.method
            val reply = when (methods.size) {
                1 -> """{"result":10,"following":false}"""
                2 -> """{"result":1}"""
                3 -> """{"result":-10,"message":"변경 실패"}"""
                else -> """{"result":1,"following":false}"""
            }
            respond(reply, headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            val entry = FollowListEntry(RemoteMember(7, email), false)
            suspend fun toggle() = entry.toggle(api, { error("Unexpected logout") }) { refreshed += it }
            toggle()
            assertFalse(entry.following)
            toggle()
            assertTrue(entry.following)
            toggle()
            assertTrue(entry.following)
            assertEquals("변경 실패", entry.error)
            toggle()
            assertNull(entry.error)
            assertFalse(entry.following)
            assertEquals(listOf(HttpMethod.Post, HttpMethod.Post, HttpMethod.Delete, HttpMethod.Delete), methods)
            assertEquals(listOf(email, email, email), refreshed)
        }
    }

    @Test
    fun defaultProfilePhotoUsesStaticImagePath() {
        val filename = "KakaoTalk_Photo_2023-04-14-21-36-15.jpeg"
        val base = KwanwooApi.BASE_URL
        val expected = "$base/img/$filename"

        assertEquals(expected, filename.profileImageUrl())
        assertEquals(expected, "/$filename".profileImageUrl())
        assertEquals(expected, "$base/$filename".profileImageUrl())
        assertEquals(expected, "/img/$filename".profileImageUrl())
        assertEquals(expected, expected.profileImageUrl())

        val uploaded = "https://images.example.invalid/profiles/member.jpeg"
        assertEquals(uploaded, uploaded.profileImageUrl())
        assertEquals("https://images.example.invalid/$filename", "https://images.example.invalid/$filename".profileImageUrl())
        assertEquals("", " ".profileImageUrl())
    }

    @Test
    fun appealEmailAllowsValidAliases() {
        assertTrue(isValidAppealEmail("First.Last+appeal@sub.example.invalid"))
        listOf("", "@", "member@", "@example.invalid", "member@@example.invalid", "mem ber@example.invalid",
            "member..name@example.invalid", "member@example..invalid", "member@-example.invalid",
            "${"a".repeat(65)}@example.invalid",
        ).forEach { address -> assertFalse(isValidAppealEmail(address), address) }
    }

    @Test
    fun guestAppealKeepsVerificationSession() = runTest {
        val email = "member@example.invalid"
        MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertNull(request.headers[HttpHeaders.Authorization])
            val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            assertEquals(email, body.getValue("email").jsonPrimitive.content)
            when (request.url.encodedPath) {
                "/api/appeal/verification/send" -> {
                    assertNull(request.headers[HttpHeaders.Cookie])
                    respond("""{"result":1,"expiresInSeconds":300,"message":"차단된 계정의 이메일이라면 인증번호가 발송됩니다"}""", headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("JSESSIONID=verification-session; Path=/; HttpOnly"),
                    ))
                }
                "/api/appeal/verification/verify" -> {
                    assertEquals("JSESSIONID=verification-session", request.headers[HttpHeaders.Cookie])
                    assertEquals("012345", body.getValue("code").jsonPrimitive.content)
                    respond("""{"result":1,"verificationToken":"verified","message":"이메일 인증이 완료되었습니다","appeals":[{"id":3,"title":"이전 상소","content":"본문","status":"REJECTED"}]}""", headers = jsonHeaders)
                }
                "/api/appeal" -> {
                    assertEquals("verified", body.getValue("verificationToken").jsonPrimitive.content)
                    assertEquals("정정 요청", body.getValue("title").jsonPrimitive.content)
                    assertEquals("검토를 요청합니다", body.getValue("content").jsonPrimitive.content)
                    assertFalse("sanctionId" in body)
                    respond("""{"result":8,"message":"상소문이 접수되었습니다","appeal":{"id":8,"title":"정정 요청","content":"검토를 요청합니다","status":"PENDING"}}""", headers = jsonHeaders)
                }
                else -> error("Unexpected appeal request")
            }
        }.use { engine ->
            val guest = GuestAppeal(engine.testApi())
            val receipt = guest.sendCode(email)
            assertEquals(300L, receipt.expiresInSeconds)
            assertEquals("차단된 계정의 이메일이라면 인증번호가 발송됩니다", receipt.message)
            val proof = guest.verify(email, "012345")
            assertEquals("이메일 인증이 완료되었습니다", proof.message)
            assertEquals("REJECTED", proof.appeals?.single()?.status)
            val result = guest.submit(AppealDraft("정정 요청", "검토를 요청합니다", email, proof.verificationToken))
            assertEquals(8L, result.result)
            assertEquals("검토를 요청합니다", result.appeal?.content)
            assertEquals("상소문이 접수되었습니다", result.message)
        }
    }

    @Test
    fun memberLoadsOwnAppealHistory() = runTest {
        MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/api/appeal/context", request.url.encodedPath)
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            respond(
                """{"result":10,"memberEmail":"member@example.invalid","sanctions":[],"appeals":[{"id":8,"title":"정정 요청","content":"검토 요청","status":"PENDING"}]}""",
                headers = jsonHeaders,
            )
        }.use { engine ->
            val history = engine.testApi().loadAppealContext()
            assertEquals("member@example.invalid", history.memberEmail)
            assertEquals("PENDING", history.appeals.single().status)
        }
    }

    @Test
    fun recoveryKeepsMailSessionAndProof() = runTest {
        val email = "member@example.invalid"
        val paths = mutableListOf<String>()
        MockEngine { request ->
            assertNull(request.headers[HttpHeaders.Authorization])
            val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            assertEquals(email, body.getValue("email").jsonPrimitive.content)
            val path = request.url.encodedPath.also(paths::add)
            when (path) {
                "/api/mail/confirm" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    respond("""{"status":"ok","expiresInSeconds":300,"resendAfterSeconds":67}""", headers = headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.SetCookie to listOf("JSESSIONID=recovery-session; Path=/; Secure; HttpOnly"),
                    ))
                }
                "/api/mail/verify" -> {
                    assertEquals("JSESSIONID=recovery-session", request.headers[HttpHeaders.Cookie])
                    assertEquals("012345", body.getValue("code").jsonPrimitive.content)
                    respond("""{"status":"ok","verificationToken":"verified"}""", headers = jsonHeaders)
                }
                "/api/member/updatePassword" -> {
                    assertEquals(HttpMethod.Patch, request.method)
                    assertEquals("verified", body.getValue("verificationToken").jsonPrimitive.content)
                    assertEquals("example-password", body.getValue("password").jsonPrimitive.content)
                    respond("""{"result":7}""", headers = jsonHeaders)
                }
                else -> error("Unexpected recovery request $path")
            }
        }.use { engine ->
            val recovery = PasswordRecovery(engine.testApi())
            assertEquals(67L, recovery.send(email).resendAfterSeconds)
            val proof = requireNotNull(recovery.verify(email, "012345").verificationToken)
            recovery.change(email, "example-password", proof)
        }
        assertEquals(listOf("/api/mail/confirm", "/api/mail/verify", "/api/member/updatePassword"), paths)
    }

    @Test
    fun passwordChangeClearsSessionOnSuccess() = runTest {
        var accepted = false
        val store = MemoryTokens()
        MockEngine { request ->
            assertEquals(HttpMethod.Patch, request.method)
            assertEquals("/api/member/updatePassword/authenticated", request.url.encodedPath)
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            assertEquals("refresh_token=test-refresh", request.headers[HttpHeaders.Cookie])
            if (accepted) respond("""{"result":7}""", headers = jsonHeaders)
            else respond("""{"message":"인증이 필요합니다"}""", HttpStatusCode.Forbidden, jsonHeaders)
        }.use { engine ->
            val api = engine.testApi(store)
            assertFailsWith<ApiException> { api.changePassword("example-password") }
            assertTrue(store.hasSession())
            accepted = true
            api.changePassword("example-password")
            assertFalse(store.hasSession())
        }
    }

    @Test
    fun contactIgnoresPlaceholderBirthday() {
        val html = """
            <input type="text" id="phone" name="phone" value="010-1234-0000" required>
            <input type="date" id="birth" name="birth" value="1997-03-20">
        """.trimIndent()
        assertEquals(MemberContact("01012340000", "1997-03-20"), parseMemberContact(html))
        assertEquals(MemberContact("01012340000", null), parseMemberContact(html.replace("1997-03-20", "1900-01-01")))
    }

    @Test
    fun followLookupReadsNextPage() = runTest {
        val cursors = mutableListOf<String>()
        MockEngine { request ->
            assertEquals("/api/follow/following", request.url.encodedPath)
            assertEquals("me@example.invalid", request.url.parameters["email"])
            val cursor = requireNotNull(request.url.parameters["cursor"]).also { cursors.add(it) }
            val memberEmail = if (cursor == "0") "another@example.invalid" else "target@example.invalid"
            respond(
                """{"following":[{"id":22,"follower":{"email":"me@example.invalid"},"following":{"email":"$memberEmail"}}],"nextCursor":${if (cursor == "0") 2 else 0}}""",
                headers = jsonHeaders,
            )
        }.use { engine ->
            assertTrue(engine.testApi().followsMember("me@example.invalid", "target@example.invalid"))
        }
        assertEquals(listOf("0", "1"), cursors)
    }
}
