package com.ikari.ridelamp

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat

class LampBleClient(
    context: Context,
    private val prefs: RidePrefs,
    private val onState: (LampState) -> Unit,
    private val onDevices: (List<LampScanItem>) -> Unit = {},
    private val onNeedPick: () -> Unit = {},
    private val allowPick: Boolean = true,
    private val onStatus: ((LampProtocol.Status?) -> Unit)? = null,
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val scanBook = LampScanBook()
    private val scanGuard = LampScanGuard()

    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter

    @Volatile
    private var stopped = true
    private var pickerOpen = false
    private var awaitingRememberedScan = false
    private var reconnectMisses = 0
    private var gatt: BluetoothGatt? = null
    private var control: BluetoothGattCharacteristic? = null
    private var statusChar: BluetoothGattCharacteristic? = null
    private var ccc: BluetoothGattDescriptor? = null
    private var ready = false
    private var connectInFlight = false
    private var reconnectAttempt = 0
    private var startPhase = false
    private var startScanAttempted = false
    private var scannedThisRound = false
    private var lastStatusAt = 0L

    @Volatile
    private var currentScanGeneration = -1

    private lateinit var queue: GattQueue

    init {
        queue = GattQueue(object : GattQueue.Listener {
            override fun start(operation: GattQueue.Operation) {
                startOperation(operation)
            }

            override fun succeeded(operation: GattQueue.Operation) {
                if (operation.kind == GattQueue.Kind.SUBSCRIBE) {
                    queue.add(GattQueue.Operation.read())
                }
                if (operation.kind == GattQueue.Kind.READ && !ready) {
                    ready = true
                    connectInFlight = false
                    reconnectAttempt = 0
                    reconnectMisses = 0
                    startPhase = false
                    startScanAttempted = false
                    scannedThisRound = false
                    awaitingRememberedScan = false
                    scanGuard.endConnect()
                    cancelConnectTimeout()
                    if (!pickerOpen) {
                        stopScan()
                    }
                    postState(LampState.Connected)
                    if (LampPickPolicy.shouldPublishPickList(pickerOpen)) {
                        postDevices(scanBook.snapshot())
                    }
                    armWatchdog()
                }
                if (operation.kind == GattQueue.Kind.WRITE) {
                    queue.add(GattQueue.Operation.read())
                }
            }

            override fun failed(operation: GattQueue.Operation) {
                onLinkLost()
            }
        })
    }

    private val reconnectRunnable = Runnable {
        if (stopped || pickerOpen || ready || connectInFlight) return@Runnable
        scannedThisRound = false
        connectRememberedOrScan()
    }

    private val scanTimeoutRunnable = Runnable {
        if (stopped || ready || pickerOpen) return@Runnable
        stopScan()
        if (!awaitingRememberedScan) {
            scheduleReconnect()
            return@Runnable
        }
        awaitingRememberedScan = false
        onRememberedScanMissed()
    }

    private val connectTimeoutRunnable = Runnable {
        if (stopped || ready) return@Runnable
        onConnectAttemptFailed()
    }

    private val connectFailedRetryRunnable = Runnable {
        if (stopped || ready || pickerOpen) return@Runnable
        onConnectAttemptFailed()
    }

    private val operationTimeoutRunnable = Runnable {
        val active = queue.active() ?: return@Runnable
        queue.complete(active, false)
    }

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            if (!ready || stopped) return
            if (SystemClock.elapsedRealtime() - lastStatusAt > WATCHDOG_MS) {
                queue.add(GattQueue.Operation.read())
            }
            handler.postDelayed(this, WATCHDOG_MS)
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val generation = currentScanGeneration
            handler.post { handleScanResult(generation, result) }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post { handleScanFailed() }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(callbackGatt: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (stopped || callbackGatt != gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    onLinkLost()
                    return@post
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    try {
                        if (!callbackGatt.discoverServices()) {
                            onLinkLost()
                        }
                    } catch (_: RuntimeException) {
                        onLinkLost()
                    }
                }
            }
        }

        override fun onServicesDiscovered(callbackGatt: BluetoothGatt, status: Int) {
            handler.post {
                if (stopped || callbackGatt != gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    onLinkLost()
                    return@post
                }
                val service = callbackGatt.getService(LampBleConfig.SERVICE_UUID)
                if (service == null) {
                    onCharacteristicsMissing()
                    return@post
                }
                control = service.getCharacteristic(LampBleConfig.CONTROL_UUID)
                statusChar = service.getCharacteristic(LampBleConfig.STATUS_UUID)
                val controlChar = control
                val notifyChar = statusChar
                if (controlChar == null || notifyChar == null ||
                    controlChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0 ||
                    notifyChar.properties and BluetoothGattCharacteristic.PROPERTY_READ == 0 ||
                    notifyChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0
                ) {
                    onCharacteristicsMissing()
                    return@post
                }
                ccc = notifyChar.getDescriptor(LampBleConfig.CCC_UUID)
                try {
                    if (ccc != null && callbackGatt.setCharacteristicNotification(notifyChar, true)) {
                        rememberConnectedDevice(callbackGatt.device)
                        queue.add(GattQueue.Operation.subscribe())
                    } else {
                        onLinkLost()
                    }
                } catch (_: RuntimeException) {
                    onLinkLost()
                }
            }
        }

        override fun onDescriptorWrite(
            callbackGatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            handler.post {
                if (callbackGatt != gatt) return@post
                if (LampBleConfig.CCC_UUID == descriptor.uuid) {
                    completed(GattQueue.Kind.SUBSCRIBE, status == BluetoothGatt.GATT_SUCCESS)
                }
            }
        }

        override fun onCharacteristicWrite(
            callbackGatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            handler.post {
                if (callbackGatt != gatt) return@post
                if (LampBleConfig.CONTROL_UUID == characteristic.uuid) {
                    completed(GattQueue.Kind.WRITE, status == BluetoothGatt.GATT_SUCCESS)
                }
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            handleRead(gatt, characteristic, value, status)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            @Suppress("DEPRECATION")
            handleRead(gatt, characteristic, characteristic.value, status)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleNotify(gatt, characteristic, value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            @Suppress("DEPRECATION")
            handleNotify(gatt, characteristic, characteristic.value)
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
        cancelTimeouts()
        releaseGatt()
        reconnectAttempt = 0
        reconnectMisses = 0
        scanGuard.endConnect()
        postStatus(null)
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
        } else if (!ready) {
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
        if (!ready) postState(LampState.Scanning)
    }

    fun stopPickerScan() {
        pickerOpen = false
        stopScan()
        if (stopped || ready) return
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

    fun connectedAddress(): String? = if (ready) prefs.lampAddress else null

    fun send(command: LampProtocol.Command): Boolean {
        if (!ready || gatt == null) return false
        return queue.add(GattQueue.Operation.write(command))
    }

    fun write(bytes: ByteArray) {
        val command = LampProtocol.Command.entries.firstOrNull {
            it.bytes().contentEquals(bytes)
        } ?: return
        send(command)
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
        try {
            connectDevice(btAdapter.getRemoteDevice(address))
        } catch (_: Exception) {
            onConnectAttemptFailed()
        }
    }

    private fun connectDevice(device: BluetoothDevice) {
        if (!scanGuard.tryBeginConnect()) return
        stopScan()
        awaitingRememberedScan = false
        releaseGatt()
        connectInFlight = true
        postState(LampState.Connecting)
        try {
            val created = device.connectGatt(
                appContext,
                false,
                gattCallback,
                BluetoothDevice.TRANSPORT_LE,
            )
            gatt = created
            if (created == null) {
                connectInFlight = false
                scanGuard.endConnect()
                onConnectAttemptFailed()
                return
            }
            scheduleConnectTimeout()
        } catch (_: RuntimeException) {
            connectInFlight = false
            scanGuard.endConnect()
            onConnectAttemptFailed()
        }
    }

    private fun scanForRemembered() {
        if (stopped || ready || pickerOpen) return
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
        currentScanGeneration = scanGuard.beginScan()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, scanCallback)
        if (timeoutMs != null) {
            handler.removeCallbacks(scanTimeoutRunnable)
            handler.postDelayed(scanTimeoutRunnable, timeoutMs)
        }
    }

    private fun handleScanResult(generation: Int, result: ScanResult) {
        if (stopped || generation != currentScanGeneration) return
        val name = result.device.name ?: result.scanRecord?.deviceName
        val upsert = scanBook.upsertDetailed(result.device.address, name)
        if (upsert.changed) {
            postDevices(upsert.items)
        }
        if (!LampPickPolicy.shouldAutoConnectOnScan(
                pickerOpen = pickerOpen,
                connected = ready,
                connectInFlight = connectInFlight,
                rememberedAddress = prefs.lampAddress,
                scannedAddress = result.device.address,
            )
        ) {
            return
        }
        if (!scanGuard.tryAcceptScanResult(generation)) return
        awaitingRememberedScan = false
        stopScan()
        connectDevice(result.device)
    }

    private fun handleScanFailed() {
        if (stopped) return
        stopScan()
        if (pickerOpen || ready) return
        if (awaitingRememberedScan) {
            awaitingRememberedScan = false
            onRememberedScanMissed()
            return
        }
        scheduleReconnect()
    }

    private fun startOperation(operation: GattQueue.Operation) {
        val currentGatt = gatt
        if (currentGatt == null) {
            queue.complete(operation, false)
            return
        }
        val started = try {
            when (operation.kind) {
                GattQueue.Kind.SUBSCRIBE -> writeCcc(currentGatt)
                GattQueue.Kind.READ -> {
                    val characteristic = statusChar
                    characteristic != null && currentGatt.readCharacteristic(characteristic)
                }
                GattQueue.Kind.WRITE -> {
                    val command = operation.command
                    val characteristic = control
                    command != null && characteristic != null &&
                        writeControl(currentGatt, characteristic, command.bytes())
                }
            }
        } catch (_: RuntimeException) {
            false
        }
        if (!started) {
            queue.complete(operation, false)
            return
        }
        handler.removeCallbacks(operationTimeoutRunnable)
        handler.postDelayed(operationTimeoutRunnable, OPERATION_TIMEOUT_MS)
    }

    private fun writeCcc(currentGatt: BluetoothGatt): Boolean {
        val descriptor = ccc ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            currentGatt.writeDescriptor(
                descriptor,
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE,
            ) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            currentGatt.writeDescriptor(descriptor)
        }
    }

    private fun writeControl(
        currentGatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        bytes: ByteArray,
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            currentGatt.writeCharacteristic(
                characteristic,
                bytes,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
            ) == BluetoothGatt.GATT_SUCCESS
        } else {
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            characteristic.value = bytes
            @Suppress("DEPRECATION")
            currentGatt.writeCharacteristic(characteristic)
        }
    }

    private fun handleRead(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray?,
        status: Int,
    ) {
        handler.post {
            if (gatt != this.gatt || LampBleConfig.STATUS_UUID != characteristic.uuid) return@post
            val ok = status == BluetoothGatt.GATT_SUCCESS && valueReceived(value)
            completed(GattQueue.Kind.READ, ok)
        }
    }

    private fun handleNotify(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray?,
    ) {
        handler.post {
            if (gatt != this.gatt || LampBleConfig.STATUS_UUID != characteristic.uuid) return@post
            valueReceived(value)
        }
    }

    private fun valueReceived(bytes: ByteArray?): Boolean {
        val parsed = LampProtocol.parse(bytes) ?: return false
        lastStatusAt = SystemClock.elapsedRealtime()
        postStatus(parsed)
        return true
    }

    private fun completed(kind: GattQueue.Kind, success: Boolean) {
        val active = queue.active() ?: return
        if (active.kind != kind) return
        handler.removeCallbacks(operationTimeoutRunnable)
        queue.complete(active, success)
    }

    private fun rememberConnectedDevice(device: BluetoothDevice) {
        val address = device.address ?: return
        val name = device.name?.trim().orEmpty().ifEmpty { prefs.lampName.orEmpty() }
        if (name.isNotEmpty()) {
            prefs.rememberLamp(address, name)
        } else {
            prefs.lampAddress = address
        }
    }

    private fun onRememberedScanMissed() {
        if (stopped || ready || pickerOpen) return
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
        scanGuard.endConnect()
        releaseGatt()
        if (pickerOpen || ready) return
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
        if (stopped || ready) return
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
        scanGuard.invalidateScan()
        currentScanGeneration = -1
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

    private fun cancelTimeouts() {
        handler.removeCallbacks(connectTimeoutRunnable)
        handler.removeCallbacks(operationTimeoutRunnable)
        handler.removeCallbacks(watchdogRunnable)
        handler.removeCallbacks(scanTimeoutRunnable)
        handler.removeCallbacks(connectFailedRetryRunnable)
    }

    private fun onCharacteristicsMissing() {
        if (stopped) return
        cancelConnectTimeout()
        connectInFlight = false
        scanGuard.endConnect()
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
        queue.clear()
        ready = false
        val current = gatt
        gatt = null
        control = null
        statusChar = null
        ccc = null
        try {
            current?.disconnect()
            current?.close()
        } catch (_: Exception) {
        }
    }

    private fun onLinkLost() {
        if (stopped) return
        val wasReady = ready
        cancelTimeouts()
        releaseGatt()
        connectInFlight = false
        scanGuard.endConnect()
        postStatus(null)
        if (LampPickPolicy.shouldPublishPickList(pickerOpen)) {
            postState(LampState.Disconnected)
            postDevices(scanBook.snapshot())
            return
        }
        if (wasReady) {
            startPhase = false
            scheduleReconnect()
            return
        }
        onConnectAttemptFailed()
    }

    private fun scheduleReconnect() {
        if (stopped || pickerOpen || ready || connectInFlight) return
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

    private fun armWatchdog() {
        handler.removeCallbacks(watchdogRunnable)
        handler.postDelayed(watchdogRunnable, WATCHDOG_MS)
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

    private fun postStatus(status: LampProtocol.Status?) {
        val callback = onStatus ?: return
        handler.post { callback(status) }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 18_000L
        private const val CONNECT_FAIL_VISIBLE_MS = 2_000L
        private const val OPERATION_TIMEOUT_MS = 6_000L
        private const val WATCHDOG_MS = 3_000L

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
