package com.foxnet.app.ui.perappvpn

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppRuleWriteQueueTest {
    @Test fun writesCompleteInSubmissionOrderAndFailureDoesNotStopQueue() {
        val queue = AppRuleWriteQueue()
        val gate = CountDownLatch(1)
        val finished = CountDownLatch(3)
        val writes = mutableListOf<Int>()
        val outcomes = mutableListOf<Boolean>()
        try {
            for (value in 1..3) {
                queue.enqueue(write = {
                    if (value == 1) check(gate.await(5, TimeUnit.SECONDS))
                    writes.add(value)
                    if (value == 2) error("test failure")
                }, completed = {
                    outcomes.add(it)
                    finished.countDown()
                })
            }
            gate.countDown()
            assertTrue(finished.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(1, 2, 3), writes)
            assertEquals(listOf(true, false, true), outcomes)
        } finally {
            gate.countDown()
            queue.close()
        }
    }
}
