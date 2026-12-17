package com.kwanwoo.app.core.navigation

import com.kwanwoo.app.PostDetail
import com.kwanwoo.app.Profile
import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.KwanwooApi
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.feature.notification.NotificationDestination
import com.kwanwoo.app.feature.notification.destination
import com.kwanwoo.app.ui.model.Screen
import io.ktor.http.Url
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AppNavigationTest {
    @Test
    fun rooftopOpensOnlyAfterRequestedLogin() {
        val navigation = AppNavigation()
        navigation.features.add(FeatureRoute.Web(EmbeddedPage.GAMES))
        navigation.afterLogin(enterRooftop = true)
        val rooftop = navigation.features.single() as FeatureRoute.Web
        assertEquals(EmbeddedPage.ROOFTOP, rooftop.page)
        assertFalse(rooftop.guestAccessible())

        navigation.closeFeature()
        assertEquals(Screen.Feed, navigation.screen)
        navigation.clearSession()
        navigation.afterLogin(enterRooftop = false)
        assertTrue(navigation.features.isEmpty())
        assertEquals(Screen.Feed, navigation.screen)
    }

    @Test
    fun videoBackKeepsTheCatalogPage() {
        val player = FeatureRoute.Web(EmbeddedPage.RECOMMENDATION)
        val start = "/recommendation?embedded=true"
        fun follow(query: String) = player.follow(Url(KwanwooApi.BASE_URL + start + query)) {
            error("Already in the member player")
        }
        assertEquals(start, player.path)
        assertFalse(player.guestAccessible())
        assertTrue(follow("&page=1"))
        assertTrue(follow("&id=21&page=1"))
        assertTrue(follow("&id=22&page=1"))
        assertEquals("$start&page=1&id=22", player.path)
        assertFalse(follow("&id=0"))
        assertFalse(follow("&page=-1"))
        assertFalse(follow("&id=1&id=2"))
        assertEquals("$start&page=1&id=22", player.path)

        assertTrue(player.backToList())
        assertEquals("$start&page=1", player.path)
        assertTrue(player.backToList())
        assertEquals(start, player.path)
        assertFalse(player.backToList())
        assertTrue(follow("&id=7&page=0"))
        assertTrue(follow("&page=0"))
        assertFalse(player.backToList())
        assertTrue(follow("&saved=true&id=9"))
        assertTrue(player.backToList())
        assertEquals("$start&saved=true", player.path)
        assertTrue(player.backToList())
        assertEquals(start, player.path)
    }

    @Test
    fun reconnectRestoresRedisPageAndOnlyItsSupportedLogFilter() {
        val admin = FeatureRoute.Web(EmbeddedPage.ADMIN)
        for (path in listOf("/admin/redis", "/admin/event-logs?broker=REDIS&extra=discard", "/admin/menu")) {
            val url = KwanwooApi.BASE_URL + path
            assertTrue(EmbeddedPage.ADMIN.permits(url))
            assertFalse(EmbeddedPage.RECOMMENDATION.permits(url))
            assertTrue(admin.follow(Url(url)) { error("Unexpected video") })
            val expected = if (path == "/admin/menu") EmbeddedPage.ADMIN.path else path.substringBefore('&')
            assertEquals(expected, admin.path)
        }
    }

    @Test
    fun viewingRecommendationsFromAdminReturnsToSettings() {
        val navigation = AppNavigation()
        val admin = FeatureRoute.Web(EmbeddedPage.ADMIN)
        navigation.features.add(admin)
        fun follow(path: String) = admin.follow(Url(KwanwooApi.BASE_URL + path)) { navigation.features.add(it) }
        assertTrue(follow("/admin/recommendation?edit=4&page=2"))
        assertFalse(follow("/recommendation"))
        val player = navigation.features.last() as FeatureRoute.Web
        assertEquals(EmbeddedPage.RECOMMENDATION, player.page)
        assertEquals("/recommendation?embedded=true", player.path)
        navigation.closeFeature()
        assertSame(admin, navigation.features.single())
        assertEquals("/admin/recommendation?page=2&edit=4", admin.path)
    }

    @Test
    fun returningFromWeekReviewDoesNotReopenACompletedTask() {
        val navigation = AppNavigation()
        val task = FeatureRoute.SelectedTodo(37)
        navigation.features.add(task)
        assertEquals(37L, task.selectedId)
        task.showList()
        navigation.features.add(FeatureRoute.Week())
        navigation.closeFeature()
        assertSame(task, navigation.features.single())
        assertNull(task.selectedId)
    }

    @Test
    fun sharedPostBackRestoresChatThenPost() {
        val navigation = AppNavigation()
        navigation.openPost(5)
        val source = navigation.postPage
        navigation.openChatRoom()
        navigation.openPost(12)
        navigation.back()
        assertEquals(Screen.ChatRoom, navigation.screen)
        navigation.back()
        assertEquals(Screen.PostDetail, navigation.screen)
        assertSame(source, navigation.postPage)
    }

    @Test
    fun tabSwitchClosesBoardSearch() {
        for (destination in listOf(Screen.Feed, Screen.Chats, Screen.Memos)) {
            val navigation = AppNavigation()
            navigation.features.add(FeatureRoute.BoardSearch())

            navigation.openScreen(destination)

            assertEquals(destination, navigation.screen)
            assertTrue(navigation.features.isEmpty())
            assertNull(navigation.boardSearch)
        }
    }

    @Test
    fun returningFromAPostKeepsSearchAndPaging() {
        val navigation = AppNavigation()
        val search = FeatureRoute.BoardSearch()
        search.state.input = "스터디"
        search.state.savedInput = true
        search.state.search()
        val pager = search.state.pager
        navigation.features.add(search)

        navigation.openPost(42)
        assertSame(search.state, navigation.boardSearch)
        navigation.back()

        assertSame(search, navigation.features.single())
        assertEquals("스터디", search.state.filters.query)
        assertTrue(search.state.filters.savedOnly)
        assertSame(pager, search.state.pager)
    }

    @Test
    fun closingPostSheetLeavesSearchOpen() {
        val navigation = AppNavigation()
        val search = FeatureRoute.BoardSearch()
        navigation.features.add(search)
        navigation.openPostSheet(PostSheet.Favorites(42))

        navigation.back()

        assertNull(navigation.postSheet)
        assertSame(search, navigation.features.single())
    }

    @Test
    fun notificationsResolveToRoutes() {
        fun destination(group: String, target: String? = null) = RemoteNotification(
            id = 1, message = "", notiGroup = group, url = target,
        ).destination()

        val reply = RemoteNotification(9, "답글", notiGroup = "REPLY", url = "42", commentId = 7, replyId = 8)
        assertEquals(NotificationDestination.Post(42, true, 7, 8), reply.destination())
        assertEquals(NotificationDestination.Post(42, true, 7), reply.copy(notiGroup = "COMMENT").destination())
        assertEquals(NotificationDestination.Followers, destination("FOLLOW"))
        assertEquals(NotificationDestination.Post(42, showComments = false), destination("FAVORITE", "42"))
        assertEquals(NotificationDestination.Post(42, showComments = true), destination("REPLY", "/comment?id=42"))
        assertEquals(NotificationDestination.Chat("room-1"), destination("CHAT", "room-1"))
        assertEquals(NotificationDestination.Chat("room-1"), destination("CALL", "/chat/chatRoom?roomId=room-1"))
        assertEquals(NotificationDestination.Account("account-1"), destination("TRAN", "account-1"))
        assertEquals(NotificationDestination.TodoReminder, destination("ADMIN", "/todo"))
        assertEquals(NotificationDestination.Admin("/admin/report?status=PENDING"), destination("ADMIN", "/admin/report?status=PENDING"))
        assertEquals(NotificationDestination.Admin("/admin/report/bugs"), destination("ADMIN", "/admin/report/bugs"))
        assertFalse(FeatureRoute.BugReport.guestAccessible())
        assertNull(destination("COMMENT", "https://example.invalid/comment?id=42"))
        assertNull(destination("COMMENT", "/comment?id=0"))
        assertNull(destination("CHAT", "/board/view?id=42"))
        assertNull(destination("ADMIN", "/admin/administrator"))
    }

    @Test
    fun incomingCallsKeepGameOnStack() {
        val navigation = AppNavigation()
        val game = FeatureRoute.Web(EmbeddedPage.GAMES)
        navigation.features.add(game)
        assertTrue(navigation.features.lastOrNull().allowsCallPrompt())
        assertSame(game, navigation.features.single())
        val rooftop = FeatureRoute.Web(EmbeddedPage.ROOFTOP)
        assertFalse(rooftop.guestAccessible())
        navigation.features.add(rooftop)
        assertTrue(rooftop.allowsCallPrompt())
        navigation.back()
        assertSame(game, navigation.features.single())
        navigation.features.add(rooftop)
        navigation.openScreen(Screen.Feed)
        assertTrue(navigation.features.isEmpty())
        assertFalse(FeatureRoute.Web(EmbeddedPage.ADMIN).allowsCallPrompt())
    }

    @Test
    fun backRestoresMemberPostAndSheet() {
        val navigation = AppNavigation()
        val author = navigation.openMember(RemoteMember(email = "author@example.invalid"))
        navigation.openPost(3)
        val originalPost = navigation.postPage
        val favorites = PostSheet.Favorites(3)
        navigation.openPostSheet(favorites)
        val liker = navigation.openMember(RemoteMember(email = "liker@example.invalid"), fromSheet = favorites)
        navigation.openPost(4)

        navigation.back()
        assertSame(liker, navigation.memberProfile)
        navigation.back()
        assertEquals(Screen.PostDetail, navigation.screen)
        assertSame(originalPost, navigation.postPage)
        assertSame(favorites, navigation.postSheet)

        navigation.back()
        assertEquals(Screen.PostDetail, navigation.screen)
        assertNull(navigation.postSheet)
        navigation.back()
        assertEquals(Screen.MemberDetail, navigation.screen)
        assertSame(author, navigation.memberProfile)
        navigation.back()
        assertEquals(Screen.Feed, navigation.screen)
    }

    @Test
    fun openingAuthorKeepsSavedBoardsRoute() {
        val navigation = AppNavigation()
        navigation.screen = Screen.Profile
        navigation.features.add(FeatureRoute.SavedBoards)
        navigation.openPost(3)
        navigation.openMember(RemoteMember(email = "author@example.invalid"))

        navigation.back()
        assertEquals(Screen.Profile, navigation.screen)
        assertEquals(FeatureRoute.SavedBoards, navigation.features.single())
    }

    @Test
    fun staleSheetActionsLeaveCurrentSheet() {
        val navigation = AppNavigation()
        val oldSheet = PostSheet.Favorites(3)
        val currentSheet = PostSheet.Favorites(4)
        navigation.openPostSheet(oldSheet)
        navigation.openPostSheet(currentSheet)

        navigation.dismissPostSheet(oldSheet)
        assertNull(navigation.openMember(RemoteMember(email = "member@example.invalid"), fromSheet = oldSheet))
        assertSame(currentSheet, navigation.postSheet)
        assertEquals(Screen.Feed, navigation.screen)
    }

    @Test
    fun replacingHistoryKeepsReturnScreen() {
        val navigation = AppNavigation()
        navigation.screen = Screen.Account
        navigation.openAccountHistory("account-1", null)
        navigation.openAccountHistory("account-2", null)

        assertEquals("account-2", navigation.accountHistory?.number)
        navigation.back()
        assertEquals(Screen.Account, navigation.screen)
    }
}
