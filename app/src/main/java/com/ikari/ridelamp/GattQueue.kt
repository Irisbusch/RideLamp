package com.ikari.ridelamp

class GattQueue(
    private val listener: Listener,
) {
    enum class Kind {
        SUBSCRIBE,
        READ,
        WRITE,
    }

    interface Listener {
        fun start(operation: Operation)
        fun succeeded(operation: Operation)
        fun failed(operation: Operation)
    }

    class Operation private constructor(
        val kind: Kind,
        val command: LampProtocol.Command?,
    ) {
        companion object {
            fun subscribe(): Operation = Operation(Kind.SUBSCRIBE, null)
            fun read(): Operation = Operation(Kind.READ, null)
            fun write(command: LampProtocol.Command): Operation = Operation(Kind.WRITE, command)
        }
    }

    private val pending = ArrayDeque<Operation>()
    private var activeOp: Operation? = null

    fun active(): Operation? = activeOp

    fun add(operation: Operation): Boolean {
        if (operation.kind == Kind.READ) {
            if (activeOp?.kind == Kind.READ) return true
            if (pending.any { it.kind == Kind.READ }) return true
        }
        if (operation.command == LampProtocol.Command.OFF) {
            pending.clear()
        }
        if (pending.size >= 10) return false
        pending.addLast(operation)
        pump()
        return true
    }

    fun complete(operation: Operation?, success: Boolean) {
        val current = activeOp ?: return
        if (operation == null || operation !== current) return
        activeOp = null
        if (!success) {
            pending.clear()
            listener.failed(current)
        } else {
            listener.succeeded(current)
            pump()
        }
    }

    fun clear() {
        activeOp = null
        pending.clear()
    }

    private fun pump() {
        if (activeOp != null || pending.isEmpty()) return
        val next = pending.removeFirst()
        activeOp = next
        listener.start(next)
    }
}
