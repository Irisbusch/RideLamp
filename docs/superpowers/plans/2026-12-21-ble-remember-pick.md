# BLE Remember + Pick Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Keep BLE GATT as the lamp link, remember the last user-picked lamp, and show a named-device picker on first use, miss, status tap, or repeated reconnect failure.

**Architecture:** Extract pure scan-book and pick-policy helpers with unit tests. Persist lamp address/name in `RidePrefs`. Extend `LampBleClient` to connect by remembered address, publish nearby named devices, and request a pick when needed. `MainActivity` hosts the overlay list; `LampDebugActivity` only talks to a remembered lamp.

**Tech Stack:** Kotlin, Android BLE GATT, SharedPreferences, ViewBinding, RecyclerView, JUnit4

**Spec:** `docs/superpowers/specs/2026-12-21-ble-remember-pick-design.md`

## Global Constraints

- Transport stays BLE GATT; do not add classic Bluetooth / SPP
- Keep the existing 4-byte `LampProtocol` packets
- Write target stays `LampBleConfig.WRITE_CHAR_UUID`; do not invent real lamp UUIDs
- Picker lists nearby BLE devices with a non-empty name; do not filter by `RideLamp` prefix
- First launch with no memory: scan and show picker; do not auto-connect the first device
- Remembered lamp: connect that address first; if start scan misses it for 11s, request pick
- Disconnect: auto-reconnect the same address with 2s → 4s → 8s, cap 15s; after 3 missed reconnect rounds, request pick
- While picker is open, pause auto-reconnect
- Closing picker without a new choice must not auto-connect a different lamp
- Debug page has no picker; if nothing is remembered, tell the user to pick on the main screen
- Verify with `.\gradlew.bat :app:testDebugUnitTest` and `.\gradlew.bat :app:assembleDebug`
- Commit only if the user explicitly asked; otherwise skip commit steps

## File Structure

| File | Role |
|------|------|
| `app/src/main/java/com/ikari/ridelamp/LampScanItem.kt` | Named scan row: address + name |
| `app/src/main/java/com/ikari/ridelamp/LampScanBook.kt` | Dedup named devices by address |
| `app/src/main/java/com/ikari/ridelamp/LampPickPolicy.kt` | Start action, 11s miss, 3 reconnect misses |
| `app/src/main/java/com/ikari/ridelamp/RidePrefs.kt` | Persist `lampAddress` / `lampName` |
| `app/src/main/java/com/ikari/ridelamp/LampBleClient.kt` | Scan, remember-connect, write, reconnect, pick callbacks |
| `app/src/main/java/com/ikari/ridelamp/LampPickAdapter.kt` | Picker RecyclerView adapter |
| `app/src/main/res/layout/item_lamp_pick.xml` | Picker row |
| `app/src/main/res/layout/activity_main.xml` | Clickable lamp status + overlay picker |
| `app/src/main/res/values/strings.xml` | Picker / fail / debug-need-pick copy |
| `app/src/main/java/com/ikari/ridelamp/MainActivity.kt` | Open picker, bind list, connect choice |
| `app/src/main/java/com/ikari/ridelamp/LampDebugActivity.kt` | Require remembered lamp |
| `app/src/test/java/com/ikari/ridelamp/LampScanBookTest.kt` | Scan book tests |
| `app/src/test/java/com/ikari/ridelamp/LampPickPolicyTest.kt` | Policy tests |
| `docs/superpowers/checklists/device-smoke.md` | BLE remember/pick smoke lines |

---

### Task 1: Scan book + display labels

**Files:**
- Create: `app/src/main/java/com/ikari/ridelamp/LampScanItem.kt`
- Create: `app/src/main/java/com/ikari/ridelamp/LampScanBook.kt`
- Create: `app/src/test/java/com/ikari/ridelamp/LampScanBookTest.kt`

**Interfaces:**
- Consumes: none
- Produces:
  - `data class LampScanItem(val address: String, val name: String)`
  - `class LampScanBook`
  - `fun upsert(address: String, name: String?): List<LampScanItem>`
  - `fun snapshot(): List<LampScanItem>`
  - `fun clear()`
  - `fun LampScanItem.displayLabel(among: List<LampScanItem>): String`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.ikari.ridelamp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LampScanBookTest {
    @Test
    fun upsert_ignoresBlankName() {
        val book = LampScanBook()
        val items = book.upsert("AA:BB:CC:DD:EE:01", "  ")
        assertTrue(items.isEmpty())
    }

    @Test
    fun upsert_dedupsByAddressAndKeepsLatestName() {
        val book = LampScanBook()
        book.upsert("AA:BB:CC:DD:EE:01", "Lamp A")
        val items = book.upsert("AA:BB:CC:DD:EE:01", "Lamp A2")
        assertEquals(1, items.size)
        assertEquals("Lamp A2", items[0].name)
    }

    @Test
    fun displayLabel_appendsAddressTailWhenNamesCollide() {
        val a = LampScanItem("AA:BB:CC:DD:EE:01", "Ride")
        val b = LampScanItem("AA:BB:CC:DD:EE:99", "Ride")
        val all = listOf(a, b)
        assertEquals("Ride · EE:01", a.displayLabel(all))
        assertEquals("Ride", a.displayLabel(listOf(a)))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampScanBookTest`

Expected: FAIL because `LampScanBook` / `LampScanItem` are missing.

- [ ] **Step 3: Write minimal implementation**

`LampScanItem.kt`:

```kotlin
package com.ikari.ridelamp

data class LampScanItem(
    val address: String,
    val name: String
) {
    fun displayLabel(among: List<LampScanItem>): String {
        val collide = among.count { it.name.equals(name, ignoreCase = true) } > 1
        if (!collide) return name
        val tail = address.takeLast(5)
        return "$name · $tail"
    }
}
```

`LampScanBook.kt`:

```kotlin
package com.ikari.ridelamp

class LampScanBook {
    private val items = LinkedHashMap<String, LampScanItem>()

    fun upsert(address: String, name: String?): List<LampScanItem> {
        val trimmed = name?.trim().orEmpty()
        if (address.isBlank() || trimmed.isEmpty()) return snapshot()
        items[address] = LampScanItem(address, trimmed)
        return snapshot()
    }

    fun snapshot(): List<LampScanItem> = items.values.toList()

    fun clear() {
        items.clear()
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampScanBookTest`

Expected: PASS

- [ ] **Step 5: Commit**

Skip unless the user asked to commit.

---

### Task 2: Pick policy

**Files:**
- Create: `app/src/main/java/com/ikari/ridelamp/LampPickPolicy.kt`
- Create: `app/src/test/java/com/ikari/ridelamp/LampPickPolicyTest.kt`

**Interfaces:**
- Consumes: none
- Produces:
  - `object LampPickPolicy`
  - `const val START_SCAN_TIMEOUT_MS = 11_000L`
  - `const val RECONNECT_MISS_LIMIT = 3`
  - `fun shouldConnectRemembered(savedAddress: String?): Boolean`
  - `fun shouldAskPickAfterStartScan(foundRemembered: Boolean): Boolean`
  - `fun shouldAskPickAfterReconnectMisses(misses: Int): Boolean`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.ikari.ridelamp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LampPickPolicyTest {
    @Test
    fun noMemory_doesNotConnectRemembered() {
        assertFalse(LampPickPolicy.shouldConnectRemembered(null))
        assertFalse(LampPickPolicy.shouldConnectRemembered("  "))
    }

    @Test
    fun memory_connectsRemembered() {
        assertTrue(LampPickPolicy.shouldConnectRemembered("AA:BB:CC:DD:EE:01"))
    }

    @Test
    fun startScanMiss_asksPick() {
        assertTrue(LampPickPolicy.shouldAskPickAfterStartScan(foundRemembered = false))
        assertFalse(LampPickPolicy.shouldAskPickAfterStartScan(foundRemembered = true))
    }

    @Test
    fun threeReconnectMisses_asksPick() {
        assertFalse(LampPickPolicy.shouldAskPickAfterReconnectMisses(2))
        assertTrue(LampPickPolicy.shouldAskPickAfterReconnectMisses(3))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampPickPolicyTest`

Expected: FAIL because `LampPickPolicy` is missing.

- [ ] **Step 3: Write minimal implementation**

```kotlin
package com.ikari.ridelamp

object LampPickPolicy {
    const val START_SCAN_TIMEOUT_MS = 11_000L
    const val RECONNECT_MISS_LIMIT = 3

    fun shouldConnectRemembered(savedAddress: String?): Boolean {
        return !savedAddress.isNullOrBlank()
    }

    fun shouldAskPickAfterStartScan(foundRemembered: Boolean): Boolean {
        return !foundRemembered
    }

    fun shouldAskPickAfterReconnectMisses(misses: Int): Boolean {
        return misses >= RECONNECT_MISS_LIMIT
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampPickPolicyTest`

Expected: PASS

- [ ] **Step 5: Commit**

Skip unless the user asked to commit.

---

### Task 3: Persist remembered lamp

**Files:**
- Modify: `app/src/main/java/com/ikari/ridelamp/RidePrefs.kt`

**Interfaces:**
- Consumes: none
- Produces:
  - `var RidePrefs.lampAddress: String?`
  - `var RidePrefs.lampName: String?`
  - `fun RidePrefs.rememberLamp(address: String, name: String)`

- [ ] **Step 1: Add lamp memory fields**

Replace `RidePrefs.kt` with:

```kotlin
package com.ikari.ridelamp

import android.content.Context

class RidePrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var gloveMode: Boolean
        get() = prefs.getBoolean(KEY_GLOVE, false)
        set(value) = prefs.edit().putBoolean(KEY_GLOVE, value).apply()

    var forceLandscape: Boolean
        get() = prefs.getBoolean(KEY_LANDSCAPE, false)
        set(value) = prefs.edit().putBoolean(KEY_LANDSCAPE, value).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean(KEY_SCREEN_ON, true)
        set(value) = prefs.edit().putBoolean(KEY_SCREEN_ON, value).apply()

    var lampAddress: String?
        get() = prefs.getString(KEY_LAMP_ADDRESS, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_LAMP_ADDRESS, value).apply()

    var lampName: String?
        get() = prefs.getString(KEY_LAMP_NAME, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_LAMP_NAME, value).apply()

    fun rememberLamp(address: String, name: String) {
        prefs.edit()
            .putString(KEY_LAMP_ADDRESS, address)
            .putString(KEY_LAMP_NAME, name)
            .apply()
    }

    companion object {
        private const val PREFS = "ride_prefs"
        private const val KEY_GLOVE = "glove_mode"
        private const val KEY_LANDSCAPE = "force_landscape"
        private const val KEY_SCREEN_ON = "keep_screen_on"
        private const val KEY_LAMP_ADDRESS = "lamp_address"
        private const val KEY_LAMP_NAME = "lamp_name"
    }
}
```

- [ ] **Step 2: Compile**

Run: `.\gradlew.bat :app:compileDebugKotlin`

Expected: BUILD SUCCESSFUL

- [ ] **Step 3: Commit**

Skip unless the user asked to commit.

---

### Task 4: LampBleClient remember / pick / reconnect

**Files:**
- Modify: `app/src/main/java/com/ikari/ridelamp/LampBleClient.kt`
- Modify: `app/src/main/java/com/ikari/ridelamp/MainActivity.kt` (constructor only)
- Modify: `app/src/main/java/com/ikari/ridelamp/LampDebugActivity.kt` (constructor only)

**Interfaces:**
- Consumes: `RidePrefs.lampAddress` / `rememberLamp`, `LampScanBook`, `LampPickPolicy`, `LampBleConfig.WRITE_CHAR_UUID`
- Produces:
  - `class LampBleClient(context, prefs, onState, onDevices = {}, onNeedPick = {})`
  - `fun start()`
  - `fun stop()`
  - `fun connect(address: String, name: String)`
  - `fun startPickerScan()`
  - `fun stopPickerScan()`
  - `fun write(bytes: ByteArray)`
  - `fun hasRememberedLamp(): Boolean`
  - `fun connectedAddress(): String?`

- [ ] **Step 1: Replace `LampBleClient.kt` with this implementation**

```kotlin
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
    private var reconnectAttempt = 0
    private var gattGeneration = 0
    private var ignoreDisconnectGeneration = -1

    private val reconnectRunnable = Runnable {
        if (stopped || pickerOpen) return@Runnable
        connectRememberedOrScan()
    }

    private val scanTimeoutRunnable = Runnable {
        if (stopped) return@Runnable
        if (pickerOpen) return@Runnable
        stopScan()
            if (awaitingRememberedScan) {
            awaitingRememberedScan = false
            reconnectMisses++
            if (reconnectAttempt == 0 &&
                LampPickPolicy.shouldAskPickAfterStartScan(foundRemembered = false)
            ) {
                requestPick()
                return@Runnable
            }
            if (LampPickPolicy.shouldAskPickAfterReconnectMisses(reconnectMisses)) {
                requestPick()
                return@Runnable
            }
        }
        scheduleReconnect()
    }

    private val connectTimeoutRunnable = Runnable {
        if (stopped || connected) return@Runnable
        scanForRemembered()
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (stopped) return
            val name = result.device.name ?: result.scanRecord?.deviceName
            val snapshot = scanBook.upsert(result.device.address, name)
            postDevices(snapshot)
            if (pickerOpen) return
            val target = prefs.lampAddress ?: return
            if (!result.device.address.equals(target, ignoreCase = true)) return
            awaitingRememberedScan = false
            stopScan()
            connectDevice(result.device)
        }

        override fun onScanFailed(errorCode: Int) {
            if (stopped) return
            stopScan()
            if (pickerOpen) return
            scheduleReconnect()
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (stopped) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> gatt.discoverServices()
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (gattGeneration == ignoreDisconnectGeneration) return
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
            reconnectMisses = 0
            postState(LampState.Connected)
        }
    }

    fun start() {
        stopped = false
        pickerOpen = false
        handler.removeCallbacks(reconnectRunnable)
        startInternal()
    }

    fun stop() {
        stopped = true
        pickerOpen = false
        handler.removeCallbacks(reconnectRunnable)
        cancelConnectTimeout()
        stopScan()
        releaseGatt(suppressDisconnectCallback = true)
        writeChar = null
        connected = false
        reconnectAttempt = 0
        reconnectMisses = 0
        postState(LampState.Disconnected)
    }

    fun connect(address: String, name: String) {
        prefs.rememberLamp(address, name)
        pickerOpen = false
        reconnectMisses = 0
        reconnectAttempt = 0
        stopped = false
        connectAddress(address)
    }

    fun startPickerScan() {
        if (stopped) stopped = false
        pickerOpen = true
        handler.removeCallbacks(reconnectRunnable)
        cancelConnectTimeout()
        scanBook.clear()
        postDevices(emptyList())
        beginScan(timeoutMs = null)
        if (!connected) postState(LampState.Scanning)
    }

    fun stopPickerScan() {
        pickerOpen = false
        stopScan()
        if (connected || stopped) return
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
        } else {
            startPickerScan()
            handler.post { onNeedPick() }
        }
    }

    private fun connectRememberedOrScan() {
        val address = prefs.lampAddress
        if (!LampPickPolicy.shouldConnectRemembered(address) || address == null) {
            startPickerScan()
            handler.post { onNeedPick() }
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
            scanForRemembered()
        }
    }

    private fun connectDevice(device: BluetoothDevice) {
        releaseGatt(suppressDisconnectCallback = true)
        gattGeneration++
        gatt = device.connectGatt(
            appContext,
            false,
            gattCallback,
            BluetoothDevice.TRANSPORT_LE,
        )
        scheduleConnectTimeout()
    }

    private fun scanForRemembered() {
        awaitingRememberedScan = true
        postState(LampState.Scanning)
        beginScan(timeoutMs = LampPickPolicy.START_SCAN_TIMEOUT_MS)
    }

    private fun beginScan(timeoutMs: Long?) {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            if (!pickerOpen) scheduleReconnect()
            return
        }
        stopScan()
        scanner.startScan(scanCallback)
        if (timeoutMs != null) {
            handler.removeCallbacks(scanTimeoutRunnable)
            handler.postDelayed(scanTimeoutRunnable, timeoutMs)
        }
    }

    private fun requestPick() {
        pickerOpen = true
        handler.removeCallbacks(reconnectRunnable)
        postState(LampState.Disconnected)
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
        if (pickerOpen) return
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        if (stopped || pickerOpen) return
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
```

Update call sites so the project compiles:

`MainActivity.kt`:

```kotlin
lampClient = LampBleClient(
    this,
    prefs,
    onState = { state -> runOnUiThread { showLampState(state) } }
)
```

`LampDebugActivity.kt`:

```kotlin
val prefs = RidePrefs(this)
lampClient = LampBleClient(
    this,
    prefs,
    onState = { state -> runOnUiThread { binding.tvLampState.text = labelFor(state) } }
)
```

- [ ] **Step 2: Compile**

Run: `.\gradlew.bat :app:compileDebugKotlin`

Expected: BUILD SUCCESSFUL

- [ ] **Step 3: Commit**

Skip unless the user asked to commit.

---

### Task 5: Main picker UI

**Files:**
- Create: `app/src/main/res/layout/item_lamp_pick.xml`
- Create: `app/src/main/java/com/ikari/ridelamp/LampPickAdapter.kt`
- Modify: `app/src/main/res/layout/activity_main.xml`
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/java/com/ikari/ridelamp/MainActivity.kt`

**Interfaces:**
- Consumes: `LampBleClient.startPickerScan()`, `stopPickerScan()`, `connect(address, name)`, `onDevices`, `onNeedPick`
- Produces: overlay ids `panel_lamp_pick`, `rv_lamp_pick`, `tv_lamp_pick_empty`, `btn_lamp_pick_close`

- [ ] **Step 1: Add strings**

Append to `strings.xml`:

```xml
<string name="lamp_pick_title">选择投影灯</string>
<string name="lamp_pick_empty">未发现设备</string>
<string name="lamp_pick_close">关闭</string>
<string name="lamp_pick_connected">当前</string>
<string name="lamp_connect_failed">灯连接失败</string>
<string name="lamp_debug_need_pick">请先在主界面选择投影灯</string>
```

- [ ] **Step 2: Add picker row layout**

Create `item_lamp_pick.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:background="@drawable/bg_poi_item"
    android:clickable="true"
    android:focusable="true"
    android:gravity="center_vertical"
    android:minHeight="@dimen/list_item_min"
    android:orientation="horizontal"
    android:paddingStart="@dimen/space_5"
    android:paddingTop="@dimen/space_3"
    android:paddingEnd="@dimen/space_4"
    android:paddingBottom="@dimen/space_3">

    <TextView
        android:id="@+id/tv_lamp_pick_name"
        android:layout_width="0dp"
        android:layout_height="wrap_content"
        android:layout_weight="1"
        android:ellipsize="end"
        android:fontFamily="sans-serif-medium"
        android:maxLines="1"
        android:textColor="@color/text_primary"
        android:textSize="16sp" />

    <TextView
        android:id="@+id/tv_lamp_pick_mark"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:text="@string/lamp_pick_connected"
        android:textColor="@color/lime"
        android:textSize="13sp"
        android:visibility="gone" />
</LinearLayout>
```

- [ ] **Step 3: Add adapter**

```kotlin
package com.ikari.ridelamp

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class LampPickAdapter(
    private val onClick: (LampScanItem) -> Unit
) : RecyclerView.Adapter<LampPickAdapter.Holder>() {

    private val items = mutableListOf<LampScanItem>()
    private var connectedAddress: String? = null

    class Holder(val root: ViewGroup) : RecyclerView.ViewHolder(root) {
        val name: TextView = root.findViewById(R.id.tv_lamp_pick_name)
        val mark: TextView = root.findViewById(R.id.tv_lamp_pick_mark)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_lamp_pick, parent, false) as ViewGroup
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.name.text = item.displayLabel(items)
        holder.mark.visibility =
            if (item.address == connectedAddress) View.VISIBLE else View.GONE
        holder.root.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size

    fun replaceAll(next: List<LampScanItem>, connectedAddress: String?) {
        this.connectedAddress = connectedAddress
        items.clear()
        items.addAll(next)
        notifyDataSetChanged()
    }
}
```

- [ ] **Step 4: Make lamp status clickable and add overlay**

In `activity_main.xml`, give the lamp status row `android:id="@+id/row_lamp_status"`, `android:clickable="true"`, `android:focusable="true"`.

Wrap the current root `LinearLayout` in a `FrameLayout`. Keep `android:id="@+id/main"` on the new `FrameLayout`. Move the existing padding / background onto the inner `LinearLayout`. Then add this overlay as the second child of the `FrameLayout`:

```xml
<LinearLayout
    android:id="@+id/panel_lamp_pick"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="#CC000000"
    android:clickable="true"
    android:orientation="vertical"
    android:padding="@dimen/screen_padding"
    android:visibility="gone">

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:gravity="center_vertical"
        android:orientation="horizontal">

        <TextView
            android:layout_width="0dp"
            android:layout_height="wrap_content"
            android:layout_weight="1"
            android:text="@string/lamp_pick_title"
            android:textColor="@color/text_primary"
            android:textSize="18sp" />

        <TextView
            android:id="@+id/btn_lamp_pick_close"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:padding="8dp"
            android:text="@string/lamp_pick_close"
            android:textColor="@color/text_secondary"
            android:textSize="15sp" />
    </LinearLayout>

    <TextView
        android:id="@+id/tv_lamp_pick_empty"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:layout_marginTop="16dp"
        android:text="@string/lamp_pick_empty"
        android:textColor="@color/text_secondary"
        android:visibility="gone" />

    <androidx.recyclerview.widget.RecyclerView
        android:id="@+id/rv_lamp_pick"
        android:layout_width="match_parent"
        android:layout_height="0dp"
        android:layout_marginTop="12dp"
        android:layout_weight="1" />
</LinearLayout>
```

Do not rename existing ids.

- [ ] **Step 5: Wire `MainActivity`**

Add fields:

```kotlin
private lateinit var lampPickAdapter: LampPickAdapter
private var lampPickerVisible = false
```

Construct the client as:

```kotlin
lampClient = LampBleClient(
    this,
    prefs,
    onState = { state -> runOnUiThread { showLampState(state) } },
    onDevices = { items -> runOnUiThread { showLampPickItems(items) } },
    onNeedPick = { runOnUiThread { openLampPicker() } }
)
```

In `onCreate`, after the POI adapter setup:

```kotlin
lampPickAdapter = LampPickAdapter { item ->
    lampClient.connect(item.address, item.name)
    hideLampPicker()
}
binding.rvLampPick.layoutManager = LinearLayoutManager(this)
binding.rvLampPick.adapter = lampPickAdapter
binding.rowLampStatus.setOnClickListener { openLampPicker() }
binding.btnLampPickClose.setOnClickListener { hideLampPicker() }
```

Add:

```kotlin
private fun openLampPicker() {
    if (!LampBleClient.hasBlePermissions(this)) {
        requestBlePermissions()
        showLampState(LampState.NeedPermission)
        return
    }
    lampPickerVisible = true
    binding.panelLampPick.visibility = View.VISIBLE
    lampClient.startPickerScan()
}

private fun hideLampPicker() {
    if (!lampPickerVisible) return
    lampPickerVisible = false
    binding.panelLampPick.visibility = View.GONE
    lampClient.stopPickerScan()
}

private fun showLampPickItems(items: List<LampScanItem>) {
    if (!lampPickerVisible) return
    lampPickAdapter.replaceAll(items, lampClient.connectedAddress())
    binding.tvLampPickEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    binding.rvLampPick.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
}
```

Keep existing `showLampState`. If `openLampPicker` is triggered from `onNeedPick` while already visible, just keep scanning.

- [ ] **Step 6: Compile**

Run: `.\gradlew.bat :app:compileDebugKotlin`

Expected: BUILD SUCCESSFUL

- [ ] **Step 7: Commit**

Skip unless the user asked to commit.

---

### Task 6: Debug page + smoke checklist + verify

**Files:**
- Modify: `app/src/main/java/com/ikari/ridelamp/LampDebugActivity.kt`
- Modify: `docs/superpowers/checklists/device-smoke.md`

**Interfaces:**
- Consumes: `RidePrefs.lampAddress`, `LampBleClient.hasRememberedLamp()`
- Produces: debug page refuses to scan-all when no lamp is remembered

- [ ] **Step 1: Gate debug connection on remembered lamp**

In `LampDebugActivity.onCreate`, after creating the client:

```kotlin
if (!LampBleClient.hasBlePermissions(this)) {
    binding.tvLampState.text = getString(R.string.lamp_need_permission)
} else if (!lampClient.hasRememberedLamp()) {
    binding.tvLampState.text = getString(R.string.lamp_debug_need_pick)
} else {
    lampClient.start()
}
```

Send buttons stay unchanged; `write` already no-ops when disconnected.

- [ ] **Step 2: Update smoke checklist lamp section**

Replace the `## 灯` section in `docs/superpowers/checklists/device-smoke.md` with:

```markdown
## 灯

- [ ] 首次无记忆：主界面弹出有名字的 BLE 列表
- [ ] 选中一盏后连接并记住；重启后优先连这盏
- [ ] 点灯状态可打开列表并换灯
- [ ] 记住的灯不在附近：弹出列表
- [ ] 关闭列表后不自动改连其他灯
- [ ] 设置 → 灯调试：无记忆时提示先在主界面选灯
- [ ] 设置 → 灯调试：左转/右转/直行/到达 hex 正确
- [ ] 导航转向时灯更新；停止发到达包
- [ ] 断连后先重连同一盏；连续找不到再弹列表
```

- [ ] **Step 3: Run unit tests and assemble**

Run:

```
.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampScanBookTest
.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampPickPolicyTest
.\gradlew.bat :app:assembleDebug
```

Expected: tests PASS; `BUILD SUCCESSFUL`

- [ ] **Step 4: Commit**

Skip unless the user asked to commit.

---

## Spec coverage self-check

| Spec requirement | Task |
|------------------|------|
| BLE GATT + 4-byte protocol unchanged | Task 4 / 6 |
| Remember address + name | Task 3 / 4 |
| First launch shows named-device picker | Task 4 / 5 |
| Relaunch prefers remembered lamp | Task 2 / 4 |
| Miss remembered lamp → picker | Task 2 / 4 / 5 |
| Tap lamp status → picker / switch | Task 5 |
| Disconnect reconnect same lamp, then picker after 3 misses | Task 2 / 4 |
| Close picker does not auto-switch | Task 4 / 5 |
| Permission / BT off / missing write UUID | Task 4 / 5 |
| Debug page uses remembered lamp only | Task 6 |
| UUID still from `LampBleConfig` | Task 4 |
| No `RideLamp` prefix filter | Task 4 |

## Self-review notes

- No TBD placeholders
- `LampScanItem`, `connect(address, name)`, `startPickerScan()`, `stopPickerScan()`, `hasRememberedLamp()` names are consistent across tasks
- Root layout wrap in Task 5 must keep existing view ids so current binding fields survive
