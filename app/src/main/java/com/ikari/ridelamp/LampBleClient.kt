package com.ikari.ridelamp

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

class LampBleClient(
    context: Context,
    private val prefs: RidePrefs,
    private val onState: (LampState) -> Unit,
    private val onDevices: (List<LampScanItem>) -> Unit = {},
    private val onNeedPick: () -> Unit = {},
    private val allowPick: Boolean = true,
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val scanBook = LampScanBook()

    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter

    @Volatile
    private var stopped = true
    private var pickerOpen = false
    private var awaitingRememberedScan = false
    private var reconnectMisses = 0
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var connected = false
    private var connectInFlight = false
    private var reconnectAttempt = 0
    private var gattGeneration = 0
    private var startPhase = false
    private var startScanAttempted = false
    private var scannedThisRound = false

    private val reconnectRunnable = Runnable {
        if (stopped || pickerOpen || connected || connectInFlight) return@Runnable
        scannedThisRound = false
        connectRememberedOrScan()
    }

    private val scanTimeoutRunnable = Runnable {
        if (stopped || connected || pickerOpen) return@Runnable
        stopScan()
        if (!awaitingRememberedScan) {
            scheduleReconnect()
            return@Runnable
        }
        awaitingRememberedScan = false
        onRememberedScanMissed()
    }

    private val connectTimeoutRunnable = Runnable {
        if (stopped || connected) return@Runnable
        onConnectAttemptFailed()
    }

    private val connectFailedRetryRunnable = Runnable {
        if (stopped || connected || pickerOpen) return@Runnable
        onConnectAttemptFailed()
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post { handleScanResult(result) }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post { handleScanFailed() }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            handler.post { handleConnectionStateChange(gatt, status, newState) }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            handler.post { handleServicesDiscovered(gatt, status) }
        }
    }

    fun start() {
        stopped = false
        pickerOpen = false
        startPhase = true
        startScanAttempted = false
        scannedThisRound = false
        reconnectMisses = 0
        reconnectAttempt = 0
        cancelPendingWork()
        startInternal()
    }

    fun stop() {
        stopped = true
        pickerOpen = false
        startPhase = false
        startScanAttempted = false
        scannedThisRound = false
        awaitingRememberedScan = false
        connectInFlight = false
        cancelPendingWork()
        releaseGatt()
        writeChar = null
        connected = false
        reconnectAttempt = 0
        reconnectMisses = 0
        postState(LampState.Disconnected)
    }

    fun connect(address: String, name: String) {
        prefs.rememberLamp(address, name)
        pickerOpen = false
        startPhase = true
        startScanAttempted = false
        scannedThisRound = false
        reconnectMisses = 0
        reconnectAttempt = 0
        stopped = false
        cancelPendingWork()
        awaitingRememberedScan = false
        connectAddress(address)
    }

    fun startPickerScan() {
        if (stopped) stopped = false
        pickerOpen = true
        awaitingRememberedScan = false
        handler.removeCallbacks(reconnectRunnable)
        // Keep an in-flight remembered connect (and its timeout) so it can still
        // succeed while the picker is open. Cancel only when nothing is connecting.
        if (!connectInFlight) {
            cancelConnectTimeout()
        } else if (!connected) {
            scheduleConnectTimeout()
        }
        scanBook.clear()
        postDevices(emptyList())
        if (!hasBlePermissions(appContext)) {
            postState(LampState.NeedPermission)
            return
        }
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            postState(LampState.BluetoothOff)
            return
        }
        beginScan(timeoutMs = null)
        if (!connected) postState(LampState.Scanning)
    }

    fun stopPickerScan() {
        pickerOpen = false
        stopScan()
        if (stopped || connected) return
        if (connectInFlight) {
            scheduleConnectTimeout()
            return
        }
        if (LampPickPolicy.shouldConnectRemembered(prefs.lampAddress)) {
            scheduleReconnect()
        } else {
            postState(LampState.Disconnected)
        }
    }

    fun hasRememberedLamp(): Boolean {
        return LampPickPolicy.shouldConnectRemembered(prefs.lampAddress)
    }

    fun connectedAddress(): String? = if (connected) prefs.lampAddress else null

    fun write(bytes: ByteArray) {
        if (!connected || writeChar == null) return
        val g = gatt ?: return
        val char = writeChar ?: return
        char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        char.value = bytes
        @Suppress("DEPRECATION")
        g.writeCharacteristic(char)
    }

    private fun startInternal() {
        if (stopped) return
        cancelConnectTimeout()
        stopScan()
        if (!hasBlePermissions(appContext)) {
            postState(LampState.NeedPermission)
            return
        }
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            postState(LampState.BluetoothOff)
            return
        }
        if (LampPickPolicy.shouldConnectRemembered(prefs.lampAddress)) {
            connectRememberedOrScan()
        } else if (allowPick) {
            startPickerScan()
            handler.post { onNeedPick() }
        } else {
            postState(LampState.Disconnected)
            handler.post { onNeedPick() }
        }
    }

    private fun connectRememberedOrScan() {
        val address = prefs.lampAddress
        if (!LampPickPolicy.shouldConnectRemembered(address) || address == null) {
            requestPick()
            return
        }
        connectAddress(address)
    }

    private fun connectAddress(address: String) {
        if (!hasBlePermissions(appContext)) {
            postState(LampState.NeedPermission)
            return
        }
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            postState(LampState.BluetoothOff)
            return
        }
        postState(LampState.Connecting)
        try {
            connectDevice(btAdapter.getRemoteDevice(address))
        } catch (_: Exception) {
            onConnectAttemptFailed()
        }
    }

    private fun connectDevice(device: BluetoothDevice) {
        stopScan()
        awaitingRememberedScan = false
        gattGeneration++
        releaseGatt()
        connectInFlight = true
        val created = device.connectGatt(
            appContext,
            false,
            gattCallback,
            BluetoothDevice.TRANSPORT_LE,
        )
        gatt = created
        if (created == null) {
            connectInFlight = false
            onConnectAttemptFailed()
            return
        }
        scheduleConnectTimeout()
    }

    private fun scanForRemembered() {
        if (stopped || connected || pickerOpen) return
        awaitingRememberedScan = true
        postState(LampState.Scanning)
        beginScan(timeoutMs = LampPickPolicy.START_SCAN_TIMEOUT_MS)
    }

    private fun beginScan(timeoutMs: Long?) {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            if (pickerOpen) {
                postState(LampState.BluetoothOff)
                return
            }
            if (awaitingRememberedScan) {
                awaitingRememberedScan = false
                onRememberedScanMissed()
            } else {
                scheduleReconnect()
            }
            return
        }
        stopScan()
        scanner.startScan(scanCallback)
        if (timeoutMs != null) {
            handler.removeCallbacks(scanTimeoutRunnable)
            handler.postDelayed(scanTimeoutRunnable, timeoutMs)
        }
    }

    private fun handleScanResult(result: ScanResult) {
        if (stopped) return
        val name = result.device.name ?: result.scanRecord?.deviceName
        val upsert = scanBook.upsertDetailed(result.device.address, name)
        if (upsert.changed) {
            postDevices(upsert.items)
        }
        if (!LampPickPolicy.shouldAutoConnectOnScan(
                pickerOpen = pickerOpen,
                connected = connected,
                connectInFlight = connectInFlight,
                rememberedAddress = prefs.lampAddress,
                scannedAddress = result.device.address,
            )
        ) {
            return
        }
        awaitingRememberedScan = false
        stopScan()
        connectDevice(result.device)
    }

    private fun handleScanFailed() {
        if (stopped) return
        stopScan()
        if (pickerOpen || connected) return
        if (awaitingRememberedScan) {
            awaitingRememberedScan = false
            onRememberedScanMissed()
            return
        }
        scheduleReconnect()
    }

    private fun handleConnectionStateChange(callbackGatt: BluetoothGatt, status: Int, newState: Int) {
        if (stopped) return
        if (callbackGatt !== gatt) return
        when (newState) {
            BluetoothProfile.STATE_CONNECTED -> {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    onLinkLost()
                    return
                }
                callbackGatt.discoverServices()
            }
            BluetoothProfile.STATE_DISCONNECTED -> onLinkLost()
        }
    }

    private fun handleServicesDiscovered(callbackGatt: BluetoothGatt, status: Int) {
        if (stopped) return
        if (callbackGatt !== gatt) return
        if (status != BluetoothGatt.GATT_SUCCESS) {
            onLinkLost()
            return
        }
        val characteristic = callbackGatt.services
            .asSequence()
            .flatMap { it.characteristics.asSequence() }
            .firstOrNull { it.uuid == LampBleConfig.WRITE_CHAR_UUID }
        if (characteristic == null) {
            onWriteCharacteristicMissing()
            return
        }
        cancelConnectTimeout()
        // Spec: while the picker is open, keep scanning and append new named devices.
        // handleScanResult() already returns early when pickerOpen || connected, so a
        // live scan will not auto-connect another lamp.
        if (!pickerOpen) {
            stopScan()
        }
        awaitingRememberedScan = false
        writeChar = characteristic
        connected = true
        connectInFlight = false
        startPhase = false
        startScanAttempted = false
        scannedThisRound = false
        reconnectAttempt = 0
        reconnectMisses = 0
        postState(LampState.Connected)
        // Unchanged scan results no longer refresh the picker, so publish the
        // current list after connect. showLampPickItems() then re-reads
        // connectedAddress() and can mark the live lamp.
        if (LampPickPolicy.shouldPublishPickList(pickerOpen)) {
            postDevices(scanBook.snapshot())
        }
    }

    private fun onRememberedScanMissed() {
        if (stopped || connected || pickerOpen) return
        if (startPhase &&
            LampPickPolicy.shouldAskPickAfterStartScan(foundRemembered = false)
        ) {
            requestPick()
            return
        }
        noteReconnectMiss()
    }

    private fun onConnectAttemptFailed() {
        if (stopped) return
        cancelConnectTimeout()
        connectInFlight = false
        releaseGatt()
        if (pickerOpen || connected) return
        if (!LampPickPolicy.shouldConnectRemembered(prefs.lampAddress)) {
            requestPick()
            return
        }
        if (startPhase) {
            if (startScanAttempted) {
                requestPick()
                return
            }
            startScanAttempted = true
            scanForRemembered()
            return
        }
        if (scannedThisRound) {
            noteReconnectMiss()
            return
        }
        scannedThisRound = true
        scanForRemembered()
    }

    private fun noteReconnectMiss() {
        reconnectMisses++
        if (LampPickPolicy.shouldAskPickAfterReconnectMisses(reconnectMisses)) {
            requestPick()
            return
        }
        scheduleReconnect()
    }

    private fun requestPick() {
        if (stopped || connected) return
        startPhase = false
        if (!allowPick) {
            if (LampPickPolicy.shouldConnectRemembered(prefs.lampAddress)) {
                reconnectMisses = 0
                scheduleReconnect()
            } else {
                postState(LampState.Disconnected)
            }
            handler.post { onNeedPick() }
            return
        }
        startPickerScan()
        handler.post { onNeedPick() }
    }

    private fun stopScan() {
        handler.removeCallbacks(scanTimeoutRunnable)
        try {
            adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Exception) {
        }
    }

    private fun scheduleConnectTimeout() {
        handler.removeCallbacks(connectTimeoutRunnable)
        handler.postDelayed(connectTimeoutRunnable, CONNECT_TIMEOUT_MS)
    }

    private fun cancelConnectTimeout() {
        handler.removeCallbacks(connectTimeoutRunnable)
    }

    private fun cancelPendingWork() {
        handler.removeCallbacks(reconnectRunnable)
        handler.removeCallbacks(connectFailedRetryRunnable)
        cancelConnectTimeout()
        stopScan()
    }

    private fun onWriteCharacteristicMissing() {
        if (stopped) return
        cancelConnectTimeout()
        connectInFlight = false
        releaseGatt()
        // Keep remembered address/name so the same lamp can be retried.
        postState(LampState.ConnectFailed)
        if (LampPickPolicy.shouldPublishPickList(pickerOpen)) {
            postDevices(scanBook.snapshot())
            return
        }
        handler.removeCallbacks(connectFailedRetryRunnable)
        handler.postDelayed(connectFailedRetryRunnable, CONNECT_FAIL_VISIBLE_MS)
    }

    private fun releaseGatt() {
        gattGeneration++
        val g = gatt
        gatt = null
        connected = false
        writeChar = null
        try {
            if (g != null) {
                @Suppress("DEPRECATION")
                g.disconnect()
                g.close()
            }
        } catch (_: Exception) {
        }
    }

    private fun onLinkLost() {
        if (stopped) return
        val wasConnected = connected
        cancelConnectTimeout()
        val g = gatt
        gatt = null
        connected = false
        connectInFlight = false
        writeChar = null
        try {
            g?.close()
        } catch (_: Exception) {
        }
        if (LampPickPolicy.shouldPublishPickList(pickerOpen)) {
            postState(LampState.Disconnected)
            postDevices(scanBook.snapshot())
            return
        }
        if (wasConnected) {
            startPhase = false
            scheduleReconnect()
            return
        }
        onConnectAttemptFailed()
    }

    private fun scheduleReconnect() {
        if (stopped || pickerOpen || connected || connectInFlight) return
        if (!LampPickPolicy.shouldConnectRemembered(prefs.lampAddress)) {
            requestPick()
            return
        }
        postState(LampState.Reconnecting)
        val delayMs = when (reconnectAttempt) {
            0 -> 2000L
            1 -> 4000L
            2 -> 8000L
            else -> 15000L
        }
        reconnectAttempt++
        handler.removeCallbacks(reconnectRunnable)
        handler.postDelayed(reconnectRunnable, delayMs)
    }

    private fun postState(state: LampState) {
        handler.post {
            if (stopped && state != LampState.Disconnected) return@post
            onState(state)
        }
    }

    private fun postDevices(items: List<LampScanItem>) {
        handler.post { onDevices(items) }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 10_000L
        private const val CONNECT_FAIL_VISIBLE_MS = 2_000L

        fun hasBlePermissions(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_SCAN,
                ) == PackageManager.PERMISSION_GRANTED &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.BLUETOOTH_CONNECT,
                    ) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
    }
}
