package com.kwanwoo.app

import com.kwanwoo.app.data.EmbeddedPage
import com.kwanwoo.app.data.RemoteMember
import com.kwanwoo.app.ui.model.Screen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AppNavigationTest {
    @Test
    fun incomingCallsCanOpenOverTheGameAndKeepItOnTheNavigationStack() {
        val navigation = AppNavigation()
        val game = FeatureRoute.Web(EmbeddedPage.GAMES)
        navigation.features.add(game)
        assertTrue(navigation.features.lastOrNull().canShowIncomingCall())
        assertSame(game, navigation.features.single())
        assertFalse(FeatureRoute.Web(EmbeddedPage.ADMIN).canShowIncomingCall())
    }

    @Test
    fun returningFromAMembersPostsRestoresTheOriginalPostAndSheetInOrder() {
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
    fun openingAPostAuthorPreservesTheSavedBoardsReturnRoute() {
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
    fun aDismissedSheetCannotOverwriteAnotherSheetOrOpenAMember() {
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
    fun replacingAccountHistoryPreservesTheScreenThatOpenedIt() {
        val navigation = AppNavigation()
        navigation.screen = Screen.Account
        navigation.openAccountHistory("account-1", null)
        navigation.openAccountHistory("account-2", null)

        assertEquals("account-2", navigation.accountHistory?.number)
        navigation.back()
        assertEquals(Screen.Account, navigation.screen)
    }
}
