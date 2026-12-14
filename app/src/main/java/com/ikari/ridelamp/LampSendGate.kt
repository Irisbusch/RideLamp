package com.ikari.ridelamp

class LampSendGate(
    private val minIntervalMs: Long = 1000L,
    private val minDistanceDeltaM: Int = 10
) {
    data class Candidate(
        val amapIconType: Int,
        val meters: Int,
        val arrived: Boolean,
        val force: Boolean = false
    )

    private var lastIcon: Int? = null
    private var lastMeters: Int = 0
    private var lastArrived: Boolean = false
    private var lastSentAt: Long = -1L

    fun shouldSend(nowMs: Long, candidate: Candidate): Boolean {
        if (candidate.force) {
            remember(nowMs, candidate)
            return true
        }
        val iconChanged = lastIcon == null || lastIcon != candidate.amapIconType
        val arrivedChanged = lastIcon != null && lastArrived != candidate.arrived
        if (iconChanged || arrivedChanged) {
            remember(nowMs, candidate)
            return true
        }
        if (lastSentAt >= 0 && nowMs - lastSentAt < minIntervalMs) {
            return false
        }
        if (kotlin.math.abs(candidate.meters - lastMeters) < minDistanceDeltaM) {
            return false
        }
        remember(nowMs, candidate)
        return true
    }

    private fun remember(nowMs: Long, candidate: Candidate) {
        lastIcon = candidate.amapIconType
        lastMeters = candidate.meters
        lastArrived = candidate.arrived
        lastSentAt = nowMs
    }
}