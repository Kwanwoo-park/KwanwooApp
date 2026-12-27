package com.kwanwoo.app.feature.member

import com.kwanwoo.app.core.network.ApiException
import com.kwanwoo.app.data.MemberSearchHit
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.data.testApi
import com.kwanwoo.app.feature.board.BoardSearchState
import com.kwanwoo.app.feature.hub.HubScope
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class MemberSearchTest {
    @Test
    fun retriesTheSameCursorAndResetsForANewName() = runTest {
        val cursors = mutableListOf<String?>()
        MockEngine { request ->
            assertEquals("/api/member/search", request.url.encodedPath)
            assertEquals("소 연", request.url.parameters["name"])
            cursors += request.url.parameters["beforeId"]
            when (cursors.size) {
                1 -> respond("""{"result":10,"list":[{"id":5000000000,"name":"소 연","profile":"/a"}],"nextBeforeId":5000000000}""", headers = jsonHeaders)
                2 -> respond("{}", HttpStatusCode.InternalServerError, jsonHeaders)
                else -> respond("""{"result":10,"list":[{"id":5000000000,"name":"소 연"},{"id":4,"name":"소 연"}],"nextBeforeId":null}""", headers = jsonHeaders)
            }
        }.use { engine ->
            val api = engine.testApi()
            val search = BoardSearchState().apply { selectScope(HubScope.MEMBER); input = " 소 연 " }
            val state = search.memberSearch
            val pager = state.pager
            suspend fun load() = pager.load(assertNotNull(pager.request), MemberSearchHit::id, { error("session") }) {
                state.load(api, it)
            }
            assertTrue(load())
            pager.loadMore()
            load()
            assertNotNull(pager.error)
            assertEquals("/a", pager.entries.single().profile)
            pager.retry()
            assertTrue(load())
            assertEquals(listOf(null, "5000000000", "5000000000"), cursors)
            assertEquals(listOf(5000000000L, 4L), pager.entries.map { it.id })
            assertNull(pager.nextPage)
            search.input = "다른 이름"
            assertTrue(search.memberSearch.pager.entries.isEmpty())
            assertEquals(0, search.memberSearch.pager.request?.page)
        }
    }

    @Test
    fun rejectsInvalidSearchAndNonAdvancingCursor() = runTest {
        MockEngine { respond("""{"result":10,"list":[],"nextBeforeId":7}""", headers = jsonHeaders) }.use { engine ->
            val api = engine.testApi()
            assertFailsWith<ApiException> { api.searchMembers(" ") }
            assertFailsWith<ApiException> { api.searchMembers("가".repeat(256)) }
            assertFailsWith<ApiException> { api.searchMembers("가", 0) }
            assertFailsWith<ApiException> { api.searchMembers("가", 7) }
            assertEquals(1, engine.requestHistory.size)
        }
    }

    @Test
    fun resolvesOnlyTheSelectedVisibleProfileAndChecksItsOwner() = runTest {
        val viewer = RemoteMember(3, "viewer@example.test", "나")
        var owner = 7
        MockEngine { request ->
            assertEquals("/member/search/detail", request.url.encodedPath)
            assertEquals("7", request.url.parameters["id"])
            assertNull(request.url.parameters["email"])
            assertEquals("Bearer test-access", request.headers[HttpHeaders.Authorization])
            if (owner == 0) return@MockEngine respond("", HttpStatusCode.Forbidden)
            respond("""
                <nav data-email="viewer@example.test"></nav>
                <div class="container" data-member-email="friend&#43;7@example.test">
                <img src="/img/f.png" id="profile">
                <div id="studio-profile-card" data-owner="$owner"></div></div>
            """)
        }.use { engine ->
            val api = engine.testApi()
            assertSame(viewer, api.resolveMember(MemberSearchHit(3, "나"), viewer))
            val hit = MemberSearchHit(7, "소연")
            assertEquals(RemoteMember(7, "friend+7@example.test", "소연", profile = "/img/f.png"), api.resolveMember(hit, viewer))
            owner = 77
            assertFailsWith<ApiException> { api.resolveMember(hit, viewer) }
            owner = 0
            assertEquals(403, assertFailsWith<ApiException> { api.resolveMember(hit, viewer) }.statusCode)
        }
    }
}
