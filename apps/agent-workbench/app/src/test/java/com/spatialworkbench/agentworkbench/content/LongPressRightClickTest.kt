package com.spatialworkbench.agentworkbench.content

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LongPressRightClickTest {
    @Test
    fun completedLongPressSendsPairedDownAndUp() = runBlocking {
        val events = mutableListOf<Boolean>()
        val delays = mutableListOf<Long>()
        var rightFired = false

        runLongPressRightClick(
            isStillValid = { true },
            onRightFired = { rightFired = true },
            onPressDown = { events += true },
            onRelease = { events += false },
            delayFn = { ms -> delays += ms },
        )

        assertTrue(rightFired)
        assertEquals(listOf(420L, 30L), delays)
        assertEquals(listOf(true, false), events)
    }

    @Test
    fun cancelledDuringHoldDelayNeverPressesRightButton() = runBlocking {
        val events = mutableListOf<Boolean>()
        var rightFired = false
        val holdStarted = CompletableDeferred<Unit>()
        val holdGate = CompletableDeferred<Unit>()

        val job = launch(Dispatchers.Unconfined) {
            runLongPressRightClick(
                isStillValid = { true },
                onRightFired = { rightFired = true },
                onPressDown = { events += true },
                onRelease = { events += false },
                delayFn = {
                    holdStarted.complete(Unit)
                    holdGate.await()
                },
            )
        }

        holdStarted.await()
        job.cancel(CancellationException("pointer exit before hold completed"))
        job.join()

        assertFalse(rightFired)
        assertTrue(events.isEmpty())
    }

    @Test
    fun cancelledDuringClickHoldWindowStillReleasesRightButton() = runBlocking {
        val events = mutableListOf<Boolean>()
        var rightFired = false
        val clickWindowEntered = CompletableDeferred<Unit>()
        val clickWindowGate = CompletableDeferred<Unit>()
        var delayCount = 0

        val job = launch(Dispatchers.Unconfined) {
            runLongPressRightClick(
                isStillValid = { true },
                onRightFired = { rightFired = true },
                onPressDown = { events += true },
                onRelease = { events += false },
                delayFn = {
                    delayCount += 1
                    if (delayCount == 2) {
                        clickWindowEntered.complete(Unit)
                        clickWindowGate.await()
                    }
                },
            )
        }

        clickWindowEntered.await()
        assertTrue(rightFired)
        assertEquals(listOf(true), events)

        // Simulate PointerEventType.Exit cancelling holdJob inside the 30ms window.
        job.cancel(CancellationException("pointer exit during 30ms right-click window"))
        job.join()

        assertEquals(listOf(true, false), events)
    }

    @Test
    fun invalidatedAtHoldBoundaryDoesNotPressRightButton() = runBlocking {
        val events = mutableListOf<Boolean>()
        var rightFired = false

        runLongPressRightClick(
            isStillValid = { false },
            onRightFired = { rightFired = true },
            onPressDown = { events += true },
            onRelease = { events += false },
            delayFn = { },
        )

        assertFalse(rightFired)
        assertTrue(events.isEmpty())
    }
}
