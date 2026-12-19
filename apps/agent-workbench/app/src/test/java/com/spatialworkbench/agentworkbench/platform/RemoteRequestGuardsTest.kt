package com.spatialworkbench.agentworkbench.platform

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteRequestGuardsTest {
    @Test
    fun remoteTaskGateAllowsOnlyOneConcurrentStarter() {
        val gate = RemoteTaskGate()
        val workers = 24
        val ready = CountDownLatch(workers)
        val go = CountDownLatch(1)
        val winners = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(workers)
        try {
            repeat(workers) { index ->
                pool.submit {
                    ready.countDown()
                    await(go)
                    if (gate.tryStart("agent-$index", "peer-$index") != null) {
                        winners.incrementAndGet()
                    }
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            go.countDown()
            pool.shutdown()
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
            assertEquals(1, winners.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun staleOrForeignLeaseCannotFinishOrClearCurrentTask() {
        val gate = RemoteTaskGate()
        val owned = gate.tryStart("agent-a", "peer-a")
        assertNotNull(owned)
        owned!!
        assertTrue(gate.isCurrent(owned))
        assertNull(gate.tryStart("agent-b", "peer-b"))

        val forged = RemoteTaskGate.Lease(agentId = owned.agentId, peerRef = owned.peerRef)
        var forgedCallbackRuns = 0
        assertFalse(
            gate.finish(forged) {
                forgedCallbackRuns += 1
            },
        )
        assertEquals(0, forgedCallbackRuns)
        assertTrue(gate.isCurrent(owned))

        var ownerCallbackRuns = 0
        assertTrue(
            gate.finish(owned) {
                ownerCallbackRuns += 1
                assertTrue(gate.isCurrent(owned))
            },
        )
        assertEquals(1, ownerCallbackRuns)
        assertFalse(gate.isCurrent(owned))

        val second = gate.tryStart("agent-b", "peer-b")
        assertNotNull(second)
        var oldCallbackRuns = 0
        assertFalse(
            gate.finish(owned) {
                oldCallbackRuns += 1
            },
        )
        assertEquals(0, oldCallbackRuns)
        assertTrue(gate.isCurrent(second!!))
    }

    @Test
    fun finishKeepsLeaseUntilOwnerStateUpdateCompletes() {
        val gate = RemoteTaskGate()
        val lease = gate.tryStart("agent-a", "peer-a")!!
        val callbackEntered = CountDownLatch(1)
        val releaseCallback = CountDownLatch(1)
        val contenderResult = AtomicReference<RemoteTaskGate.Lease?>()
        val contenderReturned = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            pool.submit {
                gate.finish(lease) {
                    callbackEntered.countDown()
                    await(releaseCallback)
                }
            }
            assertTrue(callbackEntered.await(5, TimeUnit.SECONDS))

            pool.submit {
                contenderResult.set(gate.tryStart("agent-b", "peer-b"))
                contenderReturned.countDown()
            }
            assertFalse("A second task must not start while the owner updates terminal state", contenderReturned.await(150, TimeUnit.MILLISECONDS))
            assertNull(contenderResult.get())

            releaseCallback.countDown()
            assertTrue(contenderReturned.await(5, TimeUnit.SECONDS))
            val next = contenderResult.get()
            assertNotNull(next)
            assertTrue(gate.isCurrent(next!!))
        } finally {
            releaseCallback.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun discoveryGenerationRejectsStaleTokensAndStaysMonotonic() {
        val guard = DiscoveryGenerationGuard()
        val first = guard.issue()
        assertTrue(guard.isCurrent(first))

        val second = guard.issue()
        assertTrue(second > first)
        assertFalse(guard.isCurrent(first))
        assertTrue(guard.isCurrent(second))

        val third = guard.issue()
        assertTrue(third > second)
        assertFalse(guard.isCurrent(second))
        assertFalse(guard.isCurrent(0L))
        assertTrue(guard.isCurrent(third))
    }

    private fun await(latch: CountDownLatch) {
        try {
            latch.await(5, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
