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
    private val onState: (LampState) -> Unit,
    private val onStatus: ((LampProtocol.Status?) -> Unit)? = null,
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = appContext.getSharedPreferences(PREFS_BIKE, Context.MODE_PRIVATE)

    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter

    @Volatile
    private var stopped = true

    private var gatt: BluetoothGatt? = null
    private var control: BluetoothGattCharacteristic? = null
    private var statusChar: BluetoothGattCharacteristic? = null
    private var ccc: BluetoothGattDescriptor? = null
    private var ready = false
    private var reconnectAttempt = 0
    private var lastStatusAt = 0L
    private val scanGuard = LampScanGuard()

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
                    reconnectAttempt = 0
                    scanGuard.endConnect()
                    postState(LampState.Connected)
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
        if (stopped) return@Runnable
        startInternal()
    }

    private val scanTimeoutRunnable = Runnable {
        if (stopped) return@Runnable
        stopScan()
        scheduleReconnect()
    }

    private val connectTimeoutRunnable = Runnable {
        if (stopped || ready) return@Runnable
        onLinkLost()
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
            handler.post {
                if (stopped) return@post
                stopScan()
                scheduleReconnect()
            }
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
                    onLinkLost()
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
                    onLinkLost()
                    return@post
                }
                ccc = notifyChar.getDescriptor(LampBleConfig.CCC_UUID)
                try {
                    if (ccc != null && callbackGatt.setCharacteristicNotification(notifyChar, true)) {
                        queue.add(GattQueue.Operation.subscribe())
                        prefs.edit().putString(KEY_ADDRESS, callbackGatt.device.address).apply()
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
        handler.removeCallbacks(reconnectRunnable)
        startInternal()
    }

    fun stop() {
        stopped = true
        handler.removeCallbacks(reconnectRunnable)
        cancelTimeouts()
        stopScan()
        releaseGatt()
        ready = false
        reconnectAttempt = 0
        scanGuard.endConnect()
        postStatus(null)
        postState(LampState.Disconnected)
    }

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
        cancelTimeouts()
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

        ready = false
        releaseGatt()

        val lastAddress = prefs.getString(KEY_ADDRESS, null)
        if (reconnectAttempt == 0 && !lastAddress.isNullOrBlank()) {
            try {
                connect(btAdapter.getRemoteDevice(lastAddress))
                return
            } catch (_: RuntimeException) {
                // Fall through to scan.
            }
        }
        startScan(btAdapter)
    }

    private fun startScan(btAdapter: BluetoothAdapter) {
        postState(LampState.Scanning)
        val scanner = btAdapter.bluetoothLeScanner
        if (scanner == null) {
            scheduleReconnect()
            return
        }
        currentScanGeneration = scanGuard.beginScan()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, scanCallback)
        handler.removeCallbacks(scanTimeoutRunnable)
        handler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS)
    }

    private fun handleScanResult(generation: Int, result: ScanResult) {
        if (stopped) return
        val record = result.scanRecord
        val name = record?.deviceName ?: result.device.name
        val uuids = record?.serviceUuids?.map { it.uuid }.orEmpty()
        if (!LampBleConfig.matchesAdvertisement(name, uuids)) return
        if (!scanGuard.tryAcceptScanResult(generation)) return
        stopScan()
        if (stopped) return
        connect(result.device)
    }

    private fun connect(device: BluetoothDevice) {
        if (!scanGuard.tryBeginConnect()) return
        stopScan()
        releaseGatt()
        postState(LampState.Connecting)
        try {
            val connectedGatt = device.connectGatt(
                appContext,
                false,
                gattCallback,
                BluetoothDevice.TRANSPORT_LE,
            )
            gatt = connectedGatt
            if (connectedGatt == null) {
                scanGuard.endConnect()
                onLinkLost()
                return
            }
            handler.removeCallbacks(connectTimeoutRunnable)
            handler.postDelayed(connectTimeoutRunnable, CONNECT_TIMEOUT_MS)
        } catch (_: RuntimeException) {
            scanGuard.endConnect()
            onLinkLost()
        }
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

    private fun stopScan() {
        handler.removeCallbacks(scanTimeoutRunnable)
        scanGuard.invalidateScan()
        currentScanGeneration = -1
        try {
            adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Exception) {
        }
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
        cancelTimeouts()
        releaseGatt()
        scanGuard.endConnect()
        postStatus(null)
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        if (stopped) return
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

    private fun cancelTimeouts() {
        handler.removeCallbacks(connectTimeoutRunnable)
        handler.removeCallbacks(operationTimeoutRunnable)
        handler.removeCallbacks(watchdogRunnable)
        handler.removeCallbacks(scanTimeoutRunnable)
    }

    private fun postState(state: LampState) {
        handler.post {
            if (stopped && state != LampState.Disconnected) return@post
            onState(state)
        }
    }

    private fun postStatus(status: LampProtocol.Status?) {
        val callback = onStatus ?: return
        handler.post { callback(status) }
    }

    companion object {
        private const val PREFS_BIKE = "bike"
        private const val KEY_ADDRESS = "address"
        private const val SCAN_TIMEOUT_MS = 12_000L
        private const val CONNECT_TIMEOUT_MS = 18_000L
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
