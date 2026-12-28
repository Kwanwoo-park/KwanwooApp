package com.kwanwoo.app.core.navigation

import com.kwanwoo.app.PostDetail
import com.kwanwoo.app.Profile
import com.kwanwoo.app.feature.hub.HubScope
import com.kwanwoo.app.feature.admin.Section
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.data.RemoteNotification
import com.kwanwoo.app.design.MobileDestination
import com.kwanwoo.app.feature.notification.NotificationDestination
import com.kwanwoo.app.feature.notification.destination
import com.kwanwoo.app.ui.model.Screen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AppNavigationTest {
    @Test
    fun mobileBarGroupsPersonalRecordsWithoutChangingItsFiveMainActions() {
        assertEquals(listOf(Screen.Feed, Screen.Chats, Screen.Write, Screen.Notifications, null),
            MobileDestination.primary.map { it.screen })
        assertEquals(MobileDestination.MORE, MobileDestination.primary.last())
        assertEquals(MobileDestination.CHAT, MobileDestination.selected(Screen.ChatRoom))
        assertEquals(MobileDestination.MORE, MobileDestination.selected(Screen.Profile))
        assertEquals(MobileDestination.WRITE, MobileDestination.selected(Screen.Write))
        assertEquals(MobileDestination.MORE, MobileDestination.selected(Screen.Memos))
        val all = MobileDestination.shortcuts(videos = true, studio = true)
        assertEquals(MobileDestination.RECORDS, all.first())
        val records = MobileDestination.records(signedIn = true, monthly = true)
        assertEquals(listOf(MobileDestination.MEMOS, MobileDestination.DIARY, MobileDestination.WEEKLY, MobileDestination.MONTHLY), records)
        assertEquals(MobileDestination.entries.toSet(), (MobileDestination.primary + all + records).toSet())
        assertTrue(all.none { it in MobileDestination.primary || it in records })
        val limited = MobileDestination.shortcuts(videos = false, studio = false)
        assertEquals(listOf(MobileDestination.VIDEOS, MobileDestination.STUDIO), all - limited.toSet())
        assertEquals(records.dropLast(1), MobileDestination.records(signedIn = true, monthly = false))
        assertEquals(listOf(MobileDestination.MEMOS), MobileDestination.records(signedIn = false, monthly = false))
    }

    @Test
    fun leavingMemosOrTodosReturnsToTheOriginOfTheShortcut() {
        val navigation = AppNavigation()
        for (source in listOf(Screen.Feed, Screen.Chats, Screen.Profile, Screen.Notifications)) {
            for (destination in listOf(Screen.Memos, Screen.Todos)) {
                navigation.openScreen(source)
                navigation.openScreen(destination)
                navigation.features.add(FeatureRoute.Week())
                navigation.back()
                assertEquals(destination, navigation.screen)
                navigation.back()
                assertEquals(source, navigation.screen)
            }
        }
    }

    @Test
    fun rooftopOpensOnlyAfterRequestedLogin() {
        val navigation = AppNavigation()
        navigation.features.add(FeatureRoute.Demo)
        navigation.afterLogin(enterRooftop = true)
        val rooftop = navigation.features.single() as FeatureRoute.Roof
        assertFalse(rooftop.watch)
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
        val player = studyFeature("/recommendation?id=22&page=1&t=4&saved=true", false) as FeatureRoute.Videos
        assertFalse(player.guestAccessible())
        assertEquals(22, player.id)
        assertEquals(4, player.seconds)
        for (query in listOf("id=0", "id=1&page=-1", "id=1&id=2", "id=2&page=1&page=1")) {
            assertNull(studyFeature("/recommendation?$query", false))
        }
        assertTrue(player.backToList())
        assertNull(player.id)
        assertEquals(0, player.seconds)
        assertEquals(1, player.page)
        assertTrue(player.saved)
        assertTrue(player.backToList())
        assertEquals(0, player.page)
        assertTrue(player.saved)
        assertTrue(player.backToList())
        assertFalse(player.saved)
        assertFalse(player.backToList())
    }

    @Test
    fun reconnectRestoresRedisPageAndOnlyItsSupportedLogFilter() {
        val path = "/admin/event-logs?broker=REDIS&extra=discard"
        assertNull(studyFeature(path, false))
        val admin = studyFeature(path, true) as FeatureRoute.Admin
        assertEquals(Section.LOGS, admin.query.section)
        assertEquals(mapOf("broker" to "REDIS"), admin.query.filters)
        assertEquals(Section.REDIS, FeatureRoute.Admin("/admin/redis").query.section)
        assertEquals(Section.STATUS, FeatureRoute.Admin("/admin/menu").query.section)
    }

    @Test
    fun viewingRecommendationsFromAdminReturnsToSettings() {
        val navigation = AppNavigation()
        val admin = FeatureRoute.Admin()
        val catalog = FeatureRoute.Videos(admin = true).apply { page = 2 }
        navigation.features.addAll(listOf(admin, catalog, FeatureRoute.Videos(4)))
        navigation.closeFeature()
        assertSame(catalog, navigation.features.last())
        assertEquals(2, catalog.page)
        navigation.closeFeature()
        assertSame(admin, navigation.features.single())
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
    fun logoutClearsTheSharedSearch() {
        val navigation = AppNavigation()
        navigation.openScreen(Screen.Search)
        navigation.search.input = "나의 기록"
        navigation.search.selectScope(HubScope.DIARY)
        navigation.clearSession()
        assertEquals("", navigation.search.input)
        assertEquals(HubScope.ALL, navigation.search.scope)
        assertFalse(navigation.search.filters.active)
    }

    @Test
    fun tabSwitchClosesBoardSearch() {
        for (destination in listOf(Screen.Feed, Screen.Chats, Screen.Memos)) {
            val navigation = AppNavigation()
            navigation.openScreen(Screen.Search)

            navigation.openScreen(destination)

            assertEquals(destination, navigation.screen)
            assertTrue(navigation.features.isEmpty())
            assertNull(navigation.boardSearch)
        }
    }

    @Test
    fun returningFromAPostKeepsSearchAndPaging() {
        val navigation = AppNavigation()
        navigation.openScreen(Screen.Search)
        val search = navigation.search
        search.input = "스터디"
        search.selectScope(HubScope.SAVED)
        val pager = search.pager

        navigation.openPost(42)
        assertSame(search, navigation.boardSearch)
        navigation.back()

        assertEquals(Screen.Search, navigation.screen)
        assertSame(search, navigation.boardSearch)
        assertEquals("스터디", search.filters.query)
        assertTrue(search.filters.savedOnly)
        assertSame(pager, search.pager)
    }

    @Test
    fun closingPostSheetLeavesSearchOpen() {
        val navigation = AppNavigation()
        navigation.openScreen(Screen.Search)
        val search = navigation.search
        navigation.openPostSheet(PostSheet.Favorites(42))

        navigation.back()

        assertNull(navigation.postSheet)
        assertEquals(Screen.Search, navigation.screen)
        assertSame(search, navigation.boardSearch)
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
        assertEquals(NotificationDestination.Support(true), destination("TRAN", "support-received"))
        assertEquals(NotificationDestination.Support(false), destination("TRAN", "support-sent"))
        assertEquals(NotificationDestination.SplitBill(42), destination("TRAN", "split-42"))
        assertEquals(NotificationDestination.TemplateOrders(true), destination("TRAN", "template-sales"))
        listOf("split-0", "split--1", "split-7/path", "split-99999999999999999999").forEach {
            assertNull(destination("TRAN", it))
        }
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
    fun incomingCallsKeepDemoOnStack() {
        val navigation = AppNavigation()
        val demo = FeatureRoute.Demo
        navigation.features.add(demo)
        assertTrue(navigation.features.lastOrNull().allowsCallPrompt())
        assertSame(demo, navigation.features.single())
        val rooftop = FeatureRoute.Roof()
        assertFalse(rooftop.guestAccessible())
        navigation.features.add(rooftop)
        assertTrue(rooftop.allowsCallPrompt())
        navigation.back()
        assertSame(demo, navigation.features.single())
        navigation.features.add(rooftop)
        navigation.openScreen(Screen.Feed)
        assertTrue(navigation.features.isEmpty())
        assertFalse(FeatureRoute.Admin().allowsCallPrompt())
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
