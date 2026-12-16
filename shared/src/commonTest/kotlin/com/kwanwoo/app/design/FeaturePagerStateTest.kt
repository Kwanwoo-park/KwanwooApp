package com.kwanwoo.app.design

import com.kwanwoo.app.feature.chat.RoomActivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class FeaturePagerStateTest {
    @Test
    fun roomEventsRefreshMembersAndDropDeletedPhotos() {
        val activity = RoomActivity()
        activity.posted("TALK")
        assertEquals(0, activity.members)
        assertEquals(0, activity.photos)
        activity.posted("ENTER")
        activity.posted("QUIT")
        activity.posted("IMAGE")
        assertEquals(2, activity.members)
        assertEquals(1, activity.photos)
        val pager = FeaturePagerState(initialItems = FeatureItems(listOf("a", "b"), 1), loadImmediately = false)
        repeat(2) { activity.removeMessage("b") }
        pager.removeAll { it in activity.removed }
        assertEquals(setOf("b"), activity.removed)
        assertEquals(listOf("a"), pager.entries)
        assertEquals(1, pager.nextPage)
        activity.reconnected()
        assertEquals(1, activity.polls)
        assertEquals(3, activity.members)
        assertEquals(2, activity.photos)
    }

    @Test
    fun failedPageRetryKeepsUniqueEntries() = runTest {
        val pager = FeaturePagerState<Int>()
        val onUnauthorized = { error("Unexpected logout") }
        val key = { id: Int -> id }
        assertTrue(pager.load(requireNotNull(pager.request), key, onUnauthorized) { FeatureItems(listOf(1, 2), 1) })
        pager.loadMore()
        val failed = requireNotNull(pager.request)
        assertFalse(pager.load(failed, key, onUnauthorized) { error("Page failed") })
        assertFalse(pager.loading)
        assertEquals(listOf(1, 2), pager.entries)

        pager.retry()
        val retry = requireNotNull(pager.request)
        assertNotSame(failed, retry)
        assertEquals(1, retry.page)
        assertTrue(pager.load(retry, key, onUnauthorized) { FeatureItems(listOf(2, 3), null) })
        assertEquals(listOf(1, 2, 3), pager.entries)
        assertNull(pager.request)
        assertNull(pager.error)
    }

    @Test
    fun cancelledPageCanLoadOnReturn() = runTest {
        val pager = FeaturePagerState<Int>()
        val pending = requireNotNull(pager.request)
        val onUnauthorized = { error("Unexpected logout") }
        assertFailsWith<CancellationException> {
            pager.load(pending, { it }, onUnauthorized) { throw CancellationException("Screen left") }
        }
        assertTrue(pager.loading)
        assertTrue(pager.load(pending, { it }, onUnauthorized) { FeatureItems(listOf(1), null) })
        assertEquals(listOf(1), pager.entries)
    }
}
