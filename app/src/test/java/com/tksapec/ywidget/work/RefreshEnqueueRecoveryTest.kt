package com.tksapec.ywidget.work

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshEnqueueRecoveryTest {
    @Test fun replaceEnqueueFailureRestoresOnlyCurrentGenerationState() = runBlocking {
        var currentGeneration = 4L
        var queued = true
        val failure = IllegalStateException("WorkManager unavailable")
        val error = runCatching {
            enqueueRefreshWithRecovery(
                replaceExistingWork = true,
                restoreQueuedState = {
                    if (currentGeneration == 4L) queued = false
                },
                enqueue = { throw failure },
            )
        }.exceptionOrNull()

        assertSame(failure, error)
        assertTrue(!queued)

        currentGeneration = 5L
        queued = true
        val laterGenerationError = runCatching {
            enqueueRefreshWithRecovery(
                replaceExistingWork = true,
                restoreQueuedState = {
                    if (currentGeneration == 4L) queued = false
                },
                enqueue = { error("still unavailable") },
            )
        }.exceptionOrNull()
        assertTrue(laterGenerationError is IllegalStateException)
        assertTrue(queued)
    }

    @Test fun keepEnqueueFailureDoesNotChangeGenerationState() = runBlocking {
        var restored = false
        val failure = runCatching {
            enqueueRefreshWithRecovery(
                replaceExistingWork = false,
                restoreQueuedState = { restored = true },
                enqueue = { error("kept existing work") },
            )
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals(false, restored)
    }

    @Test fun cancellationIsNeverConvertedIntoEnqueueFailureRecovery() = runBlocking {
        var restored = false
        val cancellation = CancellationException("cancelled")
        val error = runCatching {
            enqueueRefreshWithRecovery(
                replaceExistingWork = true,
                restoreQueuedState = { restored = true },
                enqueue = { throw cancellation },
            )
        }.exceptionOrNull()
        assertSame(cancellation, error)
        assertEquals(false, restored)
    }
}
