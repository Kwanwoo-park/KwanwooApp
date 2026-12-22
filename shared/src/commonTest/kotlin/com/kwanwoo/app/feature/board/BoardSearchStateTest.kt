package com.kwanwoo.app.feature.board

import com.kwanwoo.app.design.FeatureItems
import com.kwanwoo.app.feature.hub.HubScope
import com.kwanwoo.app.ui.model.Post
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class BoardSearchStateTest {
    @Test
    fun filtersApplyOnSubmitAndClearOnReset() {
        val search = BoardSearchState()
        assertNull(search.pager.request)

        search.input = "  C++ & Java  "
        assertFalse(search.filters.active)
        assertNull(search.pager.request)

        search.selectScope(HubScope.SAVED)
        assertEquals(BoardSearchFilters("C++ & Java", savedOnly = true), search.filters)
        assertEquals(0, search.pager.request?.page)

        search.showMatches(BoardSearchGroup.AUTHOR, 2)
        assertEquals(BoardSearchGroup.AUTHOR, search.matchPage.group)
        assertEquals(2, search.matchPage.index)
        assertEquals("C++ & Java", search.filters.query)

        search.reset()
        assertNull(search.matchPage.group)
        assertEquals(0, search.matchPage.index)
        assertEquals("", search.input)
        assertEquals(HubScope.ALL, search.scope)
        assertFalse(search.filters.active)
        assertNull(search.pager.request)

        search.selectScope(HubScope.SAVED)
        assertTrue(search.filters.active)
        assertEquals(0, search.pager.request?.page)
    }

    @Test
    fun changingScopeAppliesTheQueryAndClearsBoardOnlyOptions() {
        val search = BoardSearchState()
        search.input = " 공통 검색 "
        search.selectScope(HubScope.SAVED)
        search.showMatches(BoardSearchGroup.REPLY, 2)
        search.selectScope(HubScope.MEMBER)
        assertEquals("공통 검색", search.filters.query)
        assertFalse(search.filters.savedOnly)
        assertNull(search.matchPage.group)
        assertNull(search.pager.request)
        search.selectScope(HubScope.BOARD)
        assertEquals("공통 검색", search.filters.query)
        assertEquals(0, search.pager.request?.page)
    }

    @Test
    fun unbookmarkRestartsSearchWithSameFilters() = runTest {
        val search = BoardSearchState()
        search.input = "스터디"
        search.selectScope(HubScope.SAVED)
        val pager = search.pager
        val post = Post(7, "회원", "스터디 기록", emptyList(), 0, 0, "", bookmarked = true)
        pager.load(requireNotNull(pager.request), Post::id, { error("Unexpected logout") }) {
            FeatureItems(listOf(post), 1)
        }

        search.updatePost(7) { it.copy(reaction = "❤️", likeCount = 1) }
        assertSame(pager, search.pager)
        assertEquals(1, search.findPost(7)?.likeCount)
        assertEquals(1, search.pager.nextPage)

        search.updatePost(7) { it.copy(bookmarked = false) }
        assertNotSame(pager, search.pager)
        assertNull(search.findPost(7))
        assertEquals(0, search.pager.request?.page)
        assertEquals(BoardSearchFilters("스터디", savedOnly = true), search.filters)
    }

    @Test
    fun unbookmarkInvalidatesAllGroupPageHits() {
        val search = BoardSearchState()
        search.input = "답글"
        search.selectScope(HubScope.SAVED)
        search.showMatches(BoardSearchGroup.REPLY, 2)
        val page = search.matchPage
        page.cards = listOf(BoardMatchCard(BoardSearchGroup.REPLY,
            listOf(BoardMatch(7, "회원", "첫 답글"), BoardMatch(7, "회원", "둘째 답글")), false))
        val detail = Post(7, "회원", "본문", emptyList(), 0, 0, "", bookmarked = true)
        search.updatePost(7, detail) { it.copy(reaction = "❤️") }
        assertSame(page, search.matchPage)
        search.updatePost(7, detail) { it.copy(bookmarked = false) }
        assertNotSame(page, search.matchPage)
        assertNull(search.matchPage.cards)
        assertEquals(BoardSearchGroup.REPLY, search.matchPage.group)
        assertEquals(2, search.matchPage.index)
        assertEquals(BoardSearchFilters("답글", true), search.filters)
    }
}
