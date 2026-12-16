package com.kwanwoo.app.feature.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class PendingMovesTest {
    @Test
    fun retriesAfterProcessRestartKeepTheKeyUntilConfirmation() = runTest {
        var data: String? = null
        fun reopen() = PendingMoves({ data }) { data = it; true }
        for (target in listOf(null, "789")) {
            var lost = ""
            assertFailsWith<IllegalStateException> {
                reopen().submit("123", 10000, target) { lost = it; error("offline") }
            }
            assertTrue(reopen().pending("123", 10000, target))
            assertNotEquals(lost, reopen().submit("123", 20000, target) { it })
            val resumed = reopen()
            assertTrue(resumed.pending("123", 10000, target))
            assertEquals(lost, resumed.submit("123", 10000, target) { it })
            assertFalse(resumed.pending("123", 10000, target))
            assertFalse(reopen().pending("123", 10000, target))
            assertNotEquals(lost, reopen().submit("123", 10000, target) { it })
        }
    }

    @Test
    fun cannotSubmitWithoutDurableStorage() = runTest {
        var sent = false
        assertFailsWith<IllegalStateException> {
            PendingMoves({ null }, { false }).submit("123", 10000, null) { sent = true }
        }
        assertFalse(sent)
    }
}
