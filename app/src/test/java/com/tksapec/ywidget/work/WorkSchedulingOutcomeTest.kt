package com.tksapec.ywidget.work

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkSchedulingOutcomeTest {
    @Test
    fun aggregateDistinguishesScheduledNotRequiredUnavailableAndFailedWork() {
        assertEquals(
            WorkSchedulingStatus.Scheduled,
            combineWorkSchedulingOutcomes(WorkSchedulingOutcome.Scheduled, WorkSchedulingOutcome.NotRequired).status,
        )
        assertEquals(
            WorkSchedulingStatus.NotRequired,
            combineWorkSchedulingOutcomes(WorkSchedulingOutcome.NotRequired, WorkSchedulingOutcome.NotRequired).status,
        )
        assertEquals(
            WorkSchedulingOutcome.YahooClientIdMissing,
            combineWorkSchedulingOutcomes(WorkSchedulingOutcome.Scheduled, WorkSchedulingOutcome.YahooClientIdMissing),
        )
        assertEquals(
            WorkSchedulingStatus.Failed,
            combineWorkSchedulingOutcomes(WorkSchedulingOutcome.YahooClientIdMissing, WorkSchedulingOutcome.Failed).status,
        )
        assertFalse(WorkSchedulingOutcome.YahooClientIdMissing.isAcceptable)
        assertTrue(WorkSchedulingOutcome.NotRequired.isAcceptable)
    }

    @Test
    fun asyncOperationFailureIsReportedAndCancellationPropagates() = runBlocking {
        assertEquals(
            WorkSchedulingOutcome.Failed,
            captureWorkSchedulingOutcome { throw IllegalStateException("enqueue failed") },
        )
        assertEquals(
            WorkSchedulingOutcome.Failed,
            awaitWorkSchedulingOperation { throw IllegalStateException("operation future failed") },
        )
        var cancellationPropagated = false
        try {
            captureWorkSchedulingOutcome { throw CancellationException("cancelled") }
        } catch (_: CancellationException) {
            cancellationPropagated = true
        }
        assertTrue(cancellationPropagated)
    }

    @Test
    fun schedulingIsNotReportedUntilTheAsyncOperationCompletes() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val completeOperation = CompletableDeferred<Unit>()
        val result = async {
            awaitWorkSchedulingOperation {
                entered.complete(Unit)
                completeOperation.await()
            }
        }

        entered.await()
        assertFalse(result.isCompleted)
        completeOperation.complete(Unit)
        assertEquals(WorkSchedulingOutcome.Scheduled, result.await())
    }
}
