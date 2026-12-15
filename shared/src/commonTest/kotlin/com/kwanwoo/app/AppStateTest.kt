package com.kwanwoo.app

import androidx.compose.runtime.mutableStateOf
import com.kwanwoo.app.data.MemoryTokens
import com.kwanwoo.app.data.MobileHost
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.ThemePreference
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.ui.model.Screen
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppStateTest {
    private fun state(scope: CoroutineScope, client: HttpClient): AppState {
        val host = MobileHost(MemoryTokens(), null, { false }, client) {}
        return AppState(host, scope, {}, "installation", ThemePreference({ null }, {}), mutableStateOf(false))
    }

    @Test
    fun logoutDropsMemberViewsEvenWithDialogsOpen() = runTest {
        HttpClient(MockEngine { error("Unexpected network request") }).use { client ->
            val app = state(backgroundScope, client)
            app.setMember(RemoteMember(1, "one@example.test"))
            app.dialogs.settingsOpen = true
            app.dialogs.deviceListOpen = true
            app.dialogs.taskBoardId = 3
            app.navigation.openPost(4)
            app.sessionExpired()

            assertFalse(app.loggedIn)
            assertNull(app.currentMember)
            assertNull(app.boards.myGallery)
            assertNull(app.navigation.postPage)
            assertEquals(Screen.Feed, app.navigation.screen)
            assertFalse(app.dialogs.settingsOpen)
            assertFalse(app.dialogs.deviceListOpen)
            assertNull(app.dialogs.taskBoardId)
        }
    }

    @Test
    fun switchingAccountsClearsViewsWithoutReusingThePreviousSession() = runTest {
        HttpClient(MockEngine { error("Unexpected network request") }).use { client ->
            val app = state(backgroundScope, client)
            val first = RemoteMember(1, "one@example.test")
            app.setMember(first)
            val boards = app.boards
            app.dialogs.settingsOpen = true
            app.navigation.openPost(8)
            app.setMember(first.copy(name = "이름 변경"))
            assertTrue(boards === app.boards)
            assertTrue(app.dialogs.settingsOpen)

            app.signIn("로그인 실패") { RemoteMember(2, "two@example.test") }
            assertTrue(app.loggedIn)
            assertTrue(boards !== app.boards)
            assertEquals("two@example.test", app.boards.myGallery?.email)
            assertFalse(app.dialogs.settingsOpen)
            assertNull(app.navigation.postPage)
            assertEquals(Screen.Feed, app.navigation.screen)
        }
    }

    @Test
    fun losingAdminRoleDiscardsTheAdminRoomList() = runTest {
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/mobile/auth/me" -> respond("""{"features":["adminChatRooms"]}""", headers = jsonHeaders)
                "/api/admin/chat/rooms" -> respond(
                    """{"rooms":[{"roomId":"a","name":"관리자 목록","participantCount":1}]}""", headers = jsonHeaders,
                )
                else -> error("Unexpected URL " + request.url)
            }
        }
        HttpClient(engine).use { client ->
            val app = state(backgroundScope, client)
            val admin = RemoteMember(1, role = "ADMIN")
            app.setMember(admin)
            app.chats.load(admin) { error("Already signed in") }
            assertEquals("a", app.chats.adminRooms.single().roomId)
            app.setMember(admin.copy(role = "USER"))
            assertTrue(app.chats.adminRooms.isEmpty())
        }
    }

    @Test
    fun failedAppendKeepsFeedAndRetrySkipsDuplicates() = runTest {
        var retry = false
        val engine = MockEngine { request ->
            assertEquals("/api/board/load", request.url.encodedPath)
            if (request.url.parameters["cursor"] == "0") {
                respond("""{"result":10,"boards":[{"id":5,"member":{}}],"nextCursor":2}""", headers = jsonHeaders)
            } else if (!retry) {
                retry = true
                respond("", HttpStatusCode.ServiceUnavailable)
            } else {
                respond("""{"result":10,"boards":[{"id":5,"member":{}},{"id":4,"member":{}}]}""", headers = jsonHeaders)
            }
        }
        HttpClient(engine).use { client ->
            val app = state(backgroundScope, client)
            app.setMember(RemoteMember(1))
            app.loadFeed()
            app.loadFeed(append = true)
            assertNotNull(app.boards.appendError)
            assertNull(app.boards.error)
            assertEquals(listOf(5L), app.boards.posts.map { it.id })
            assertEquals(1, app.boards.nextPage)
            app.loadFeed(append = true)
            assertEquals(listOf(5L, 4L), app.boards.posts.map { it.id })
            assertNull(app.boards.nextPage)
            assertNull(app.boards.appendError)
            assertEquals(1, app.boards.revision)
        }
    }

    @Test
    fun updatesReachFeedAndDetailAndDeleteReturnsToFeed() = runTest {
        val post = """{"id":42,"member":{"email":"me@example.test"}}"""
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/board/load" -> respond("""{"result":10,"boards":[$post]}""", headers = jsonHeaders)
                "/api/board/detail" -> respond("""{"board":$post,"bookmarked":true}""", headers = jsonHeaders)
                "/api/board/view/delete" -> respond("")
                else -> error("Unexpected request")
            }
        }
        HttpClient(engine).use { client ->
            val app = state(backgroundScope, client)
            app.setMember(RemoteMember(1, "me@example.test"))
            app.loadFeed()
            val boards = app.boards
            app.navigation.openPost(42)
            val page = assertNotNull(app.navigation.postPage)
            boards.loadDetail(page)
            assertTrue(boards.posts.single().bookmarked)
            boards.updatePost(42) { it.copy(commentCount = it.commentCount + 1) }
            val postInFeed = boards.posts.single()
            assertEquals(1, postInFeed.commentCount)
            assertEquals(postInFeed, page.detail?.post)
            assertNull(boards.delete(postInFeed, page))
            assertTrue(boards.posts.isEmpty())
            assertEquals(Screen.Feed, app.navigation.screen)
        }
    }
}
