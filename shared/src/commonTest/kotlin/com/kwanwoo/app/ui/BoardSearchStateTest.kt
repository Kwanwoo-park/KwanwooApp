package com.kwanwoo.app.ui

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
    fun filtersApplyOnlyOnSubmitAndResetClearsBoth() {
        val search = BoardSearchState()
        assertNull(search.pager.request)

        search.input = "  C++ & Java  "
        search.savedInput = true
        assertFalse(search.filters.active)
        assertNull(search.pager.request)

        search.search()
        assertEquals(BoardSearchFilters("C++ & Java", savedOnly = true), search.filters)
        assertEquals(0, search.pager.request?.page)

        search.reset()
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
    fun bookmarkRemovalRestartsSavedSearchWithoutLosingTheFilters() = runTest {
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
}
