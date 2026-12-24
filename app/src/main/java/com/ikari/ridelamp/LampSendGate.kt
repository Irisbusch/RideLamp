package com.ikari.ridelamp

class LampSendGate(
    private val turnRefreshMs: Long = 25_000L,
) {
    private var lastCommand: LampProtocol.Command? = null
    private var lastSentAt: Long = -1L

    fun shouldSend(
        nowMs: Long,
        command: LampProtocol.Command,
        force: Boolean = false,
    ): Boolean {
        if (force) return true
        if (lastCommand == null || lastCommand != command) return true
        if (isTurn(command) && lastSentAt >= 0 && nowMs - lastSentAt >= turnRefreshMs) {
            return true
        }
        return false
    }

    fun markSent(nowMs: Long, command: LampProtocol.Command) {
        lastCommand = command
        lastSentAt = nowMs
    }

    private fun isTurn(command: LampProtocol.Command): Boolean {
        return command == LampProtocol.Command.LEFT ||
            command == LampProtocol.Command.RIGHT ||
            command == LampProtocol.Command.HAZARD
    }
}
