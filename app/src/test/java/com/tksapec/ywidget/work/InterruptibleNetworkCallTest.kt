package com.tksapec.ywidget.work

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Test

class InterruptibleNetworkCallTest {
    @Test fun cancellationInterruptsBlockingNetworkCallThread() = runBlocking {
        val entered = CountDownLatch(1)
        val interrupted = AtomicBoolean(false)
        val job = launch {
            runInterruptibleNetworkCall {
                entered.countDown()
                try {
                    Thread.sleep(TimeUnit.MINUTES.toMillis(1))
                } catch (error: InterruptedException) {
                    interrupted.set(true)
                    throw error
                }
            }
        }

        assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
        job.cancelAndJoin()
        assertTrue(interrupted.get())
    }
}
