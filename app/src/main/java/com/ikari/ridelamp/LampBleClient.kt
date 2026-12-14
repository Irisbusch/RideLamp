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
    private val onState: (LampState) -> Unit,
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter

    @Volatile
    private var stopped = true

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var connected = false
    private var reconnectAttempt = 0

    /** GATT instance generation; disconnect callbacks for an older gen are ignored after intentional release. */
    private var gattGeneration = 0
    private var ignoreDisconnectGeneration = -1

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
        if (stopped || connected) return@Runnable
        onLinkLost()
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (stopped) return
            val name = result.device.name ?: result.scanRecord?.deviceName
            if (name?.startsWith(LampBleConfig.DEVICE_NAME_PREFIX, ignoreCase = true) != true) {
                return
            }
            stopScan()
            if (stopped) return
            postState(LampState.Connecting)
            releaseGatt(suppressDisconnectCallback = true)
            if (stopped) return
            gattGeneration++
            gatt = result.device.connectGatt(
                appContext,
                false,
                gattCallback,
                BluetoothDevice.TRANSPORT_LE,
            )
            scheduleConnectTimeout()
        }

        override fun onScanFailed(errorCode: Int) {
            if (stopped) return
            stopScan()
            scheduleReconnect()
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (stopped) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    gatt.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (gattGeneration == ignoreDisconnectGeneration) {
                        return
                    }
                    onLinkLost()
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (stopped) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                onLinkLost()
                return
            }
            val characteristic = gatt.services
                .asSequence()
                .flatMap { it.characteristics.asSequence() }
                .firstOrNull { it.uuid == LampBleConfig.WRITE_CHAR_UUID }
            if (characteristic == null) {
                onLinkLost()
                return
            }
            cancelConnectTimeout()
            writeChar = characteristic
            connected = true
            reconnectAttempt = 0
            postState(LampState.Connected)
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
        cancelConnectTimeout()
        stopScan()
        releaseGatt(suppressDisconnectCallback = true)
        writeChar = null
        connected = false
        reconnectAttempt = 0
        postState(LampState.Disconnected)
    }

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

        connected = false
        writeChar = null
        releaseGatt(suppressDisconnectCallback = true)

        postState(LampState.Scanning)
        val scanner = btAdapter.bluetoothLeScanner
        if (scanner == null) {
            scheduleReconnect()
            return
        }
        scanner.startScan(scanCallback)
        handler.removeCallbacks(scanTimeoutRunnable)
        handler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS)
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

    /**
     * Tears down the current GATT. When [suppressDisconnectCallback] is true, the next
     * STATE_DISCONNECTED for this generation will not trigger reconnect (intentional close).
     */
    private fun releaseGatt(suppressDisconnectCallback: Boolean) {
        if (suppressDisconnectCallback) {
            ignoreDisconnectGeneration = gattGeneration
        }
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
        cancelConnectTimeout()
        val g = gatt
        gatt = null
        connected = false
        writeChar = null
        try {
            g?.close()
        } catch (_: Exception) {
        }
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

    private fun postState(state: LampState) {
        handler.post {
            if (stopped && state != LampState.Disconnected) return@post
            onState(state)
        }
    }

    companion object {
        private const val SCAN_TIMEOUT_MS = 11_000L
        private const val CONNECT_TIMEOUT_MS = 10_000L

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