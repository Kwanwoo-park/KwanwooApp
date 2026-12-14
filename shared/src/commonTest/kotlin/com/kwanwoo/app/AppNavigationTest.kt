package com.kwanwoo.app

import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.ui.model.Screen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AppNavigationTest {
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
