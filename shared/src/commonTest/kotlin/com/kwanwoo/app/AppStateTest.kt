package com.kwanwoo.app

import androidx.compose.runtime.mutableStateOf
import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.PostSheet
import com.kwanwoo.app.data.MemoryTokens
import com.kwanwoo.app.data.MobileHost
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.data.ThemePreference
import com.kwanwoo.app.data.jsonHeaders
import com.kwanwoo.app.feature.notification.AppNotifications
import com.kwanwoo.app.feature.studio.StudioTab
import com.kwanwoo.app.ui.model.Screen
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

class AppStateTest {
    private fun state(scope: CoroutineScope, client: HttpClient, location: String? = null): AppState {
        val host = MobileHost(MemoryTokens(), null, { false }, client) {}
        return AppState(host, scope, {}, "installation", ThemePreference({ null }, {}), mutableStateOf(false), location)
    }

    @Test
    fun loginCooldownAppliesOnlyToTheLimitedAccount() = runTest {
        HttpClient(MockEngine { error("Unexpected request") }).use { client ->
            val app = state(backgroundScope, client)
            var attempts = 0
            suspend fun attempt(email: String, status: Int) {
                app.signIn("로그인 실패", email) {
                    attempts++
                    throw com.kwanwoo.app.core.network.ApiException("실패", status, retryAfterSeconds = 7200)
                }
            }
            attempt(" One@example.test ", 429)
            assertTrue(assertNotNull(app.loginWait("one@example.test")).remaining() > 3600L)
            attempt("ONE@EXAMPLE.TEST", 429)
            assertEquals(1, attempts)
            attempt("two@example.test", 503)
            assertEquals(2, attempts)
            assertNull(app.loginWait("two@example.test"))
            assertEquals("실패", app.loginError)
        }
    }

    @Test
    fun openingMemosDuringSignInSharesMemberLookupAndRejectsLateSessions() = runTest {
        val requested = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var requests = 0
        HttpClient(MockEngine { request ->
            assertEquals("/api/mobile/auth/me", request.url.encodedPath)
            requests++
            requested.complete(Unit)
            release.await()
            respond("""{"id":7}""", headers = jsonHeaders)
        }).use { client ->
            val app = state(backgroundScope, client)
            val feed = async { app.ensureMember() }
            requested.await()
            val memos = async { app.ensureMember() }
            release.complete(Unit)
            feed.await()
            memos.await()
            assertEquals(1, requests)
            assertEquals(7L, app.currentMember?.id)
        }

        val fetching = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        HttpClient(MockEngine {
            fetching.complete(Unit)
            finish.await()
            respond("""{"id":7}""", headers = jsonHeaders)
        }).use { client ->
            val app = state(backgroundScope, client)
            val load = async { app.ensureMember() }
            fetching.await()
            app.sessionExpired()
            finish.complete(Unit)
            load.join()
            assertTrue(load.isCancelled)
            assertNull(app.currentMember)
        }
    }

    @Test
    fun restorationRequiresMatchingMemberAndPreservesPostOrigin() = runTest {
        HttpClient(MockEngine { error("Unexpected request") }).use { client ->
            val member = RemoteMember(3, "me@example.test")
            val app = state(backgroundScope, client)
            app.setMember(member)
            app.navigation.openScreen(Screen.Notifications)
            app.navigation.openPost(42)
            app.boards.openComments(42, 10, 11)
            val location = assertNotNull(app.saveLocation())
            assertFalse(location.contains(member.email))
            val restored = state(backgroundScope, client, location)
            restored.restoreLocation()
            assertEquals(Screen.Feed, restored.navigation.screen)
            restored.setMember(member)
            restored.restoreLocation()
            assertEquals(42L, restored.navigation.postPage?.id)
            val sheet = restored.navigation.postSheet as PostSheet.Comments
            assertEquals(11L, sheet.state.replyId)
            restored.navigation.back()
            restored.navigation.back()
            assertEquals(Screen.Notifications, restored.navigation.screen)

            for (bad in listOf(location, "incomplete")) {
                val other = state(backgroundScope, client, bad)
                other.setMember(RemoteMember(4))
                other.restoreLocation()
                assertEquals(Screen.Feed, other.navigation.screen)
                assertNull(other.navigation.postPage)
            }
        }
    }

    @Test
    fun restoresOnlyJoinedRoomsAndSkipsStaleDestinations() = runTest {
        var joined = true
        var requests = 0
        HttpClient(MockEngine { request ->
            assertEquals("/api/chat/rooms", request.url.encodedPath)
            requests++
            respond(if (joined) """{"result":1,"list":[{"roomId":"a"}]}""" else """{"result":1,"list":[]}""", headers = jsonHeaders)
        }).use { client ->
            fun create(saved: String? = null) = state(backgroundScope, client, saved).apply { setMember(RemoteMember(7)) }
            val first = create()
            first.navigation.openScreen(Screen.Chats)
            first.chats.open(assertNotNull(first.chats.findJoinedRoom("a")))
            val saved = assertNotNull(first.saveLocation())
            val second = create(saved)
            second.restoreLocation()
            assertEquals("a", second.chats.current?.roomId)
            second.navigation.back()
            assertEquals(Screen.Chats, second.navigation.screen)
            joined = false
            val removed = create(saved)
            removed.restoreLocation()
            assertNull(removed.chats.current)
            assertEquals(Screen.Chats, removed.navigation.screen)
            val moved = create(saved)
            moved.openWeekReview()
            moved.restoreLocation()
            assertTrue(moved.features.single() is FeatureRoute.Week)
            assertEquals(3, requests)
        }
    }

    @Test
    fun operationsAlertOpensAndMarksReadOnlyForAdmins() = runTest {
        var reads = 0
        HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/notification/mark-as-read" -> { reads++; respond("") }
                "/api/notification/count/unread" -> respond("""{"count":0}""", headers = jsonHeaders)
                else -> error("Unexpected request")
            }
        }).use { client ->
            val app = state(backgroundScope, client)
            val alert = RemoteNotification(42, "경보", notiGroup = "ADMIN", url = "/studio#ops")
            val notifications = AppNotifications(app.api)
            app.setMember(RemoteMember(1))
            assertNotNull(app.openNotification(alert, notifications)).join()
            assertTrue(app.features.isEmpty())
            assertEquals(0, reads)
            app.setMember(RemoteMember(1, role = "ADMIN"))
            assertNotNull(app.openNotification(alert, notifications)).join()
            assertEquals(com.kwanwoo.app.feature.admin.Section.OPS, (app.features.single() as FeatureRoute.Admin).query.section)
            assertEquals(1, reads)
        }
    }

    @Test
    fun delayedSavedMessageLookupDoesNotOverrideAnotherScreen() = runTest {
        val requested = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        HttpClient(MockEngine { request ->
            assertEquals("/api/chat/rooms", request.url.encodedPath)
            requested.complete(Unit)
            release.await()
            respond("""{"result":1,"list":[{"roomId":"team"}]}""", headers = jsonHeaders)
        }).use { client ->
            val app = state(backgroundScope, client)
            app.setMember(RemoteMember(1))
            val origin = FeatureRoute.Studio(StudioTab.SAVED)
            app.features.add(origin)
            app.openTodoSource("/chat/chatRoom?roomId=team&messageId=m1")
            requested.await()
            app.navigation.openScreen(Screen.Todos)
            release.complete(Unit)
            kotlinx.coroutines.yield()
            assertEquals(Screen.Todos, app.navigation.screen)
            assertNull(app.chats.current)
        }
    }

    @Test
    fun chatNotificationIsReadOnlyOnceAfterResolvingMembership() = runTest {
        var joined = false
        var reads = 0
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/chat/rooms" -> respond(
                    if (joined) """{"result":1,"list":[{"roomId":"target"}]}""" else """{"result":1,"list":[]}""",
                    headers = jsonHeaders,
                )
                "/api/notification/mark-as-read" -> {
                    assertEquals("23", request.url.parameters["id"])
                    reads++
                    respond("")
                }
                "/api/notification/count/unread" -> respond("""{"count":0}""", headers = jsonHeaders)
                else -> error("Unexpected request")
            }
        }
        HttpClient(engine).use { client ->
            val app = state(backgroundScope, client)
            app.setMember(RemoteMember(1, "first@example.test"))
            val alerts = AppNotifications(app.api)
            val alert = RemoteNotification(23, "새 메시지", notiGroup = "CHAT", url = "target")
            assertNotNull(app.openNotification(alert.copy(url = null), alerts)).join()
            assertNotNull(app.openNotification(alert, alerts)).join()
            assertEquals(0, reads)
            assertNull(app.chats.current)
            joined = true
            val pending = assertNotNull(app.openNotification(alert, alerts))
            assertNull(app.openNotification(alert, alerts))
            pending.join()
            assertEquals("target", app.chats.current?.roomId)
            assertEquals(1, reads)
        }
    }

    @Test
    fun postAlertsRequireVisibleContentAndDoNotLoadItTwice() = runTest {
        var loads = 0
        val reads = mutableListOf<String?>()
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/board/detail" -> {
                    loads++
                    if (request.url.parameters["id"] != "42") respond("", HttpStatusCode.Forbidden)
                    else respond("""{"board":{"id":42,"member":{"email":"me@example.test"}}}""", headers = jsonHeaders)
                }
                "/api/account/list" -> respond("""{"result":1,"list":[]}""", headers = jsonHeaders)
                "/api/notification/mark-as-read" -> {
                    reads.add(request.url.parameters["id"])
                    respond("")
                }
                "/api/notification/count/unread" -> respond("""{"count":0}""", headers = jsonHeaders)
                else -> error("Unexpected request")
            }
        }
        HttpClient(engine).use { client ->
            val app = state(backgroundScope, client)
            app.setMember(RemoteMember(1, "me@example.test"))
            app.navigation.openScreen(Screen.Notifications)
            val alerts = AppNotifications(app.api)
            val alert = RemoteNotification(4, "답글", notiGroup = "REPLY", url = "42", commentId = 1, replyId = 2)
            for (invalid in listOf(alert.copy(url = "0"), alert.copy(url = "11"), alert.copy(notiGroup = "TRAN"))) {
                assertNotNull(app.openNotification(invalid, alerts)).join()
                assertEquals(Screen.Notifications, app.navigation.screen)
                assertTrue(reads.isEmpty())
            }
            assertNotNull(app.openNotification(alert, alerts)).join()
            val page = assertNotNull(app.navigation.postPage)
            assertEquals(42L, page.detail?.post?.id)
            assertNotNull(app.navigation.postSheet)
            app.boards.loadDetail(page)
            assertEquals(2, loads)
            assertEquals(listOf<String?>("4"), reads)
            assertEquals(1, alerts.listRevision)
        }
    }

    @Test
    fun slowAlertLookupMustNotReplaceNewerNavigation() = runTest {
        val loading = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val engine = MockEngine { request ->
            assertEquals("/api/board/detail", request.url.encodedPath)
            loading.complete(Unit)
            release.await()
            respond("""{"board":{"id":42,"member":{"email":"me@example.test"}}}""", headers = jsonHeaders)
        }
        HttpClient(engine).use { client ->
            val app = state(backgroundScope, client)
            app.setMember(RemoteMember(1))
            val alert = RemoteNotification(4, "좋아요", notiGroup = "FAVORITE", url = "42")
            val opening = assertNotNull(app.openNotification(alert, AppNotifications(app.api)))
            loading.await()
            app.navigation.openScreen(Screen.Chats)
            release.complete(Unit)
            opening.join()
            assertEquals(Screen.Chats, app.navigation.screen)
            assertNull(app.navigation.postPage)
        }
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
