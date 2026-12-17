package com.kwanwoo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceLockTest {
    private val prompts = mutableListOf<UnlockRequest>()
    private val saved = mutableListOf<String>()
    private val lock = DeviceLock("MEMO", prompts::add, saved::add)

    @Test
    fun staleResultCannotApproveAnotherPrompt() {
        lock.request()
        val first = prompts.single()
        lock.reset()
        lock.request(LockMode.OFF)
        first.complete(true)
        assertTrue(lock.busy)
        assertFalse(lock.unlocked)
        assertEquals(LockMode.MEMO, lock.mode)
        assertTrue(saved.isEmpty())

        prompts.last().complete(false)
        assertFalse(lock.busy)
        assertTrue(lock.failed)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun unlockIsTemporaryAndDoesNotRewritePreferences() {
        lock.request()
        lock.request(LockMode.OFF)
        val prompt = prompts.single()
        prompt.complete(true)
        prompt.complete(false)
        assertTrue(lock.unlocked)
        assertFalse(lock.failed)
        assertTrue(saved.isEmpty())
        lock.reset()
        assertFalse(lock.unlocked)
    }

    @Test
    fun changeRequiresApprovalAndDoesNotUnlockAnUnvisitedSection() {
        lock.request(LockMode.ACCOUNT)
        assertEquals(LockMode.MEMO, lock.mode)
        assertTrue(saved.isEmpty())
        prompts.single().complete(true)
        assertEquals(LockMode.ACCOUNT, lock.mode)
        assertFalse(lock.unlocked)
        lock.request(LockMode.ALL)
        prompts.last().complete(true)
        assertTrue(lock.unlocked)
        assertEquals(listOf("ACCOUNT", "ALL"), saved)
    }
}
