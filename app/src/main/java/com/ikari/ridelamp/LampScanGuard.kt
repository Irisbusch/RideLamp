package com.ikari.ridelamp

class LampScanGuard {
    private var generation = 0
    private var activeGeneration = -1
    private var connecting = false

    @Synchronized
    fun beginScan(): Int {
        generation += 1
        activeGeneration = generation
        return generation
    }

    @Synchronized
    fun invalidateScan() {
        activeGeneration = -1
        generation += 1
    }

    @Synchronized
    fun tryAcceptScanResult(callbackGeneration: Int): Boolean {
        if (connecting) return false
        if (activeGeneration < 0 || callbackGeneration != activeGeneration) return false
        activeGeneration = -1
        return true
    }

    @Synchronized
    fun tryBeginConnect(): Boolean {
        if (connecting) return false
        connecting = true
        return true
    }

    @Synchronized
    fun endConnect() {
        connecting = false
    }
}
