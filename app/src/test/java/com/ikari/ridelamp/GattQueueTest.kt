package com.ikari.ridelamp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GattQueueTest {
    private val started = mutableListOf<GattQueue.Operation>()
    private val succeeded = mutableListOf<GattQueue.Operation>()
    private val failed = mutableListOf<GattQueue.Operation>()
    private val queue = GattQueue(object : GattQueue.Listener {
        override fun start(operation: GattQueue.Operation) {
            started.add(operation)
        }

        override fun succeeded(operation: GattQueue.Operation) {
            succeeded.add(operation)
        }

        override fun failed(operation: GattQueue.Operation) {
            failed.add(operation)
        }
    })

    @Test
    fun add_startsFirstOperationImmediately() {
        assertTrue(queue.add(GattQueue.Operation.subscribe()))
        assertEquals(1, started.size)
        assertEquals(GattQueue.Kind.SUBSCRIBE, started[0].kind)
        assertEquals(started[0], queue.active())
    }

    @Test
    fun completeSuccess_pumpsNext() {
        queue.add(GattQueue.Operation.subscribe())
        queue.add(GattQueue.Operation.read())
        queue.complete(started[0], true)
        assertEquals(2, started.size)
        assertEquals(GattQueue.Kind.READ, started[1].kind)
        assertEquals(1, succeeded.size)
    }

    @Test
    fun completeFailure_clearsPendingAndReportsFailed() {
        queue.add(GattQueue.Operation.subscribe())
        queue.add(GattQueue.Operation.write(LampProtocol.Command.LEFT))
        queue.complete(started[0], false)
        assertEquals(1, failed.size)
        assertEquals(1, started.size)
        assertEquals(null, queue.active())
    }

    @Test
    fun duplicateRead_isIgnoredWhileReadActiveOrPending() {
        queue.add(GattQueue.Operation.read())
        assertTrue(queue.add(GattQueue.Operation.read()))
        assertEquals(1, started.size)

        queue.complete(started[0], true)
        queue.add(GattQueue.Operation.write(LampProtocol.Command.ON))
        assertTrue(queue.add(GattQueue.Operation.read()))
        assertTrue(queue.add(GattQueue.Operation.read()))
        queue.complete(started[1], true)
        assertEquals(3, started.size)
        assertEquals(GattQueue.Kind.READ, started[2].kind)
    }

    @Test
    fun offCommand_clearsPendingBeforeEnqueue() {
        queue.add(GattQueue.Operation.write(LampProtocol.Command.LEFT))
        queue.add(GattQueue.Operation.write(LampProtocol.Command.RIGHT))
        queue.add(GattQueue.Operation.write(LampProtocol.Command.OFF))
        queue.complete(started[0], true)
        assertEquals(2, started.size)
        assertEquals(LampProtocol.Command.OFF, started[1].command)
    }

    @Test
    fun pendingLimit_rejectsEleventhWaitingOp() {
        queue.add(GattQueue.Operation.write(LampProtocol.Command.ON))
        repeat(10) {
            assertTrue(queue.add(GattQueue.Operation.write(LampProtocol.Command.LEFT)))
        }
        assertFalse(queue.add(GattQueue.Operation.write(LampProtocol.Command.RIGHT)))
    }
}
