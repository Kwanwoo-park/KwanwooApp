package com.kwanwoo.app.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeaturePagerStateTest {
    @Test
    fun aFailedPageCanBeRetriedWithoutDuplicatingExistingEntries() = runTest {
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
    fun aCancelledPageRemainsAvailableWhenTheScreenReturns() = runTest {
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
