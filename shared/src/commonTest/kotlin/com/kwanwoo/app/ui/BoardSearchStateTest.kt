package com.kwanwoo.app.ui

import com.kwanwoo.app.data.BoardMatch
import com.kwanwoo.app.data.BoardMatchCard
import com.kwanwoo.app.data.BoardSearchGroup
import com.kwanwoo.app.ui.model.Post
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BoardSearchStateTest {
    @Test
    fun filtersApplyOnSubmitAndClearOnReset() {
        val search = BoardSearchState()
        assertNull(search.pager.request)

        search.input = "  C++ & Java  "
        search.savedInput = true
        assertFalse(search.filters.active)
        assertNull(search.pager.request)

        search.search()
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
        assertFalse(search.savedInput)
        assertFalse(search.filters.active)
        assertNull(search.pager.request)

        search.savedInput = true
        search.search()
        assertTrue(search.filters.active)
        assertEquals(0, search.pager.request?.page)
    }

    @Test
    fun unbookmarkRestartsSearchWithSameFilters() = runTest {
        val search = BoardSearchState()
        search.input = "스터디"
        search.savedInput = true
        search.search()
        val pager = search.pager
        val post = Post(7, "회원", "스터디 기록", emptyList(), 0, 0, "", bookmarked = true)
        pager.load(requireNotNull(pager.request), Post::id, { error("Unexpected logout") }) {
            FeatureItems(listOf(post), 1)
        }

        search.updatePost(7) { it.copy(liked = true, likeCount = 1) }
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
        search.savedInput = true
        search.input = "답글"
        search.search()
        search.showMatches(BoardSearchGroup.REPLY, 2)
        val page = search.matchPage
        page.cards = listOf(BoardMatchCard(BoardSearchGroup.REPLY,
            listOf(BoardMatch(7, "회원", "첫 답글"), BoardMatch(7, "회원", "둘째 답글")), false))
        val detail = Post(7, "회원", "본문", emptyList(), 0, 0, "", bookmarked = true)
        search.updatePost(7, detail) { it.copy(liked = true) }
        assertSame(page, search.matchPage)
        search.updatePost(7, detail) { it.copy(bookmarked = false) }
        assertNotSame(page, search.matchPage)
        assertNull(search.matchPage.cards)
        assertEquals(BoardSearchGroup.REPLY, search.matchPage.group)
        assertEquals(2, search.matchPage.index)
        assertEquals(BoardSearchFilters("답글", true), search.filters)
    }
}
