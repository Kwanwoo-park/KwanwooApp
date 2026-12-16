package com.kwanwoo.app.feature.member

import com.kwanwoo.app.data.BoardLoadResponse
import com.kwanwoo.app.data.RemoteBoard
import com.kwanwoo.app.data.RemoteBoardImage
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class ProfileGalleryTest {
    @Test
    fun deletionAndRetryKeepPhotosInServerOrder() = runTest {
        val member = RemoteMember(email = "member@example.test")
        val ids = (1L..32L).toMutableList()
        val requests = mutableListOf<Int>()
        var failNext = false
        MockEngine { request ->
            assertEquals("/api/board/member/detail", request.url.encodedPath)
            assertEquals(member.email, request.url.parameters["email"])
            assertEquals("30", request.url.parameters["limit"])
            val page = requireNotNull(request.url.parameters["cursor"]).toInt()
            requests += page
            if (failNext) {
                failNext = false
                return@MockEngine respond("", HttpStatusCode.ServiceUnavailable)
            }
            val boards = ids.drop(page * 30).take(30).map { id ->
                val photos = if (id == 2L) listOf(RemoteBoardImage("/first.jpg"), RemoteBoardImage("/second.jpg")) else emptyList()
                RemoteBoard(id, member = member, img = photos)
            }
            val next = if ((page + 1) * 30 < ids.size) page + 2 else 0
            respond(Json.encodeToString(BoardLoadResponse(10, boards, next, totalCount = ids.size.toLong())), headers = jsonHeaders)
        }.use { engine ->
            val api = engine.testApi()
            val gallery = ProfilePosts(member.email)
            suspend fun load() = gallery.load(api, assertNotNull(gallery.pager.request)) { error("Unexpected sign-out") }
            load()
            assertEquals(32L, gallery.count)
            assertTrue(gallery.pager.entries.first().images.isEmpty())
            assertTrue(gallery.pager.entries[1].images.first().endsWith("/first.jpg"))
            val scroll = gallery.pager.listState
            ids.remove(1L)
            gallery.remove(1L)
            assertSame(scroll, gallery.pager.listState)
            assertEquals(31L, gallery.count)

            gallery.pager.loadMore()
            load()
            gallery.pager.loadMore()
            failNext = true
            load()
            assertNotNull(gallery.pager.error)
            assertEquals(30, gallery.pager.entries.size)
            gallery.pager.retry()
            load()
            assertNull(gallery.pager.nextPage)
            assertEquals(ids, gallery.pager.entries.map { it.id })
            assertEquals(listOf(0, 0, 1, 1), requests)

            gallery.refresh()
            assertTrue(gallery.pager.entries.isEmpty())
            assertEquals(0, gallery.pager.request?.page)
        }
    }

    @Test
    fun profileCountsAndTransferFollowTheViewedMemberPage() = runTest {
        val htmlHeaders = headersOf(HttpHeaders.ContentType, "text/html")
        MockEngine { request ->
            if (request.url.encodedPath == "/api/mobile/auth/me") return@MockEngine respond("{}", headers = jsonHeaders)
            val email = request.url.parameters["email"]
            assertEquals(if (email == "me") "/member/detail" else "/member/search/detail", request.url.encodedPath)
            val transfer = if (email == "recipient") """<a id="memberTransferBtn" href="/account/transfer">계좌이체</a>""" else ""
            respond("""
                <label class="form-label" id="follower_label" onclick="openFollowerModal('me')">12</label>
                <label class="form-label" id="following_label">0</label>
                $transfer
            """.trimIndent(), headers = htmlHeaders)
        }.use { engine ->
            val api = engine.testApi()
            assertEquals(ProfileInfo(12, 0, false), api.loadProfileInfo("me", own = true))
            assertEquals(ProfileInfo(12, 0, true), api.loadProfileInfo("recipient", own = false))
            assertEquals(ProfileInfo(12, 0, false), api.loadProfileInfo("other", own = false))
        }
    }
}
