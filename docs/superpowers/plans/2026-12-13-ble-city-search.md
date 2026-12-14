# BLE 发灯 + 定位城市 POI 搜索 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** App 启动自动 BLE 连灯并发导航包（节流），HUD 显示连接状态；POI 搜索改用定位城市。

**Architecture:** 轻量回调式。新增 `LampBleConfig` / `LampBleClient` / `LampSendGate`；扩展 `LampProtocol`、`OnceLocator`、`PoiSearcher`、`RideNavigator`、`MainActivity` 与布局。

**Tech Stack:** Kotlin、Android BLE GATT、高德定位/搜索/导航 SDK、JUnit4 单测、View Binding

## Global Constraints

- 设备名/UUID 为可改占位：`RideLamp`、`0000fff0-...`、`0000fff1-...`（见 spec）
- 停止与到达均发 `arrived=true` 包
- 启动自动扫连；断线指数退避重连（2s→4s→8s，封顶 15s）
- 发灯节流：状态变立即发；否则最短 1s，且距离变化 ≥10m 才发
- 搜索城市：定位城市；空则 `""`（全国）并提示
- 项目当前无 git：所有 Commit 步骤改为跳过（仅记录变更）
- 不做真 GPS 模式、地图、前台 Service、设备列表

---

## File Structure

| 文件 | 职责 |
|------|------|
| `app/src/main/java/com/ikari/ridelamp/LampBleConfig.kt` | BLE 占位常量 |
| `app/src/main/java/com/ikari/ridelamp/LampState.kt` | 连接状态枚举 |
| `app/src/main/java/com/ikari/ridelamp/LampSendGate.kt` | 纯逻辑节流门控 |
| `app/src/main/java/com/ikari/ridelamp/LampBleClient.kt` | 扫/连/写/重连 |
| `app/src/main/java/com/ikari/ridelamp/LampProtocol.kt` | 组包 + 便捷方法 |
| `app/src/main/java/com/ikari/ridelamp/LocatedPoint.kt` | 坐标+城市 |
| `app/src/main/java/com/ikari/ridelamp/OnceLocator.kt` | 返回 `LocatedPoint` |
| `app/src/main/java/com/ikari/ridelamp/PoiSearcher.kt` | `search(keyword, city, …)` |
| `app/src/main/java/com/ikari/ridelamp/RideNavigator.kt` | 导航回调里经 Gate 发灯 |
| `app/src/main/java/com/ikari/ridelamp/MainActivity.kt` | 权限、连灯、城市缓存、状态 UI |
| `app/src/main/AndroidManifest.xml` | BLE 权限 |
| `app/src/main/res/layout/activity_main.xml` | `tv_lamp_status` |
| `app/src/main/res/values/strings.xml` | 状态文案 |
| `app/src/test/java/com/ikari/ridelamp/LampProtocolTest.kt` | 协议单测 |
| `app/src/test/java/com/ikari/ridelamp/LampSendGateTest.kt` | 节流单测 |

---

### Task 1: LampProtocol 便捷方法 + 单测

**Files:**
- Modify: `app/src/main/java/com/ikari/ridelamp/LampProtocol.kt`
- Create: `app/src/test/java/com/ikari/ridelamp/LampProtocolTest.kt`

**Interfaces:**
- Consumes: 现有 `packet(iconType, meters, arrived)`
- Produces:
  - `fun guidance(amapIconType: Int, meters: Int): ByteArray`
  - `fun arrivedPacket(meters: Int = 0): ByteArray`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.ikari.ridelamp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class LampProtocolTest {
    @Test
    fun guidance_mapsLeftTurnAndDistance() {
        // AMap icon 2 = 左转 → lamp icon 1; meters 300; flags = 1
        val bytes = LampProtocol.guidance(2, 300)
        assertEquals(4, bytes.size)
        assertEquals(1, bytes[0].toInt() and 0xFF)
        assertEquals(0x01, bytes[1].toInt() and 0xFF)
        assertEquals(0x2C, bytes[2].toInt() and 0xFF)
        assertEquals(1, bytes[3].toInt() and 0xFF)
    }

    @Test
    fun arrivedPacket_setsArrivedFlag() {
        val bytes = LampProtocol.arrivedPacket()
        assertEquals(4, bytes[3].toInt() and 0xFF) // flags = 2|1
        assertEquals(4, bytes[0].toInt() and 0xFF) // icon for type 16
    }

    @Test
    fun toHex_formatsBytes() {
        assertEquals("01 00 64 01", LampProtocol.toHex(byteArrayOf(1, 0, 100, 1)))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampProtocolTest`

Expected: FAIL（`guidance` / `arrivedPacket` 未定义）

- [ ] **Step 3: Write minimal implementation**

在 `LampProtocol.kt` 末尾（`object` 内）增加：

```kotlin
fun guidance(amapIconType: Int, meters: Int): ByteArray {
    return packet(amapIconType, meters, arrived = false)
}

fun arrivedPacket(meters: Int = 0): ByteArray {
    return packet(16, meters, arrived = true)
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampProtocolTest`

Expected: PASS

- [ ] **Step 5: Commit**

跳过（无 git）。

---

### Task 2: LampSendGate 节流 + 单测

**Files:**
- Create: `app/src/main/java/com/ikari/ridelamp/LampSendGate.kt`
- Create: `app/src/test/java/com/ikari/ridelamp/LampSendGateTest.kt`

**Interfaces:**
- Consumes: 无
- Produces:
  - `class LampSendGate(private val minIntervalMs: Long = 1000L, private val minDistanceDeltaM: Int = 10)`
  - `data class Candidate(val amapIconType: Int, val meters: Int, val arrived: Boolean, val force: Boolean = false)`
  - `fun shouldSend(nowMs: Long, candidate: Candidate): Boolean` — true 表示应发送，并更新内部「上次已发送」状态

- [ ] **Step 1: Write the failing test**

```kotlin
package com.ikari.ridelamp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LampSendGateTest {
    private val gate = LampSendGate()

    @Test
    fun firstUpdate_sends() {
        assertTrue(gate.shouldSend(0, LampSendGate.Candidate(2, 100, false)))
    }

    @Test
    fun sameIcon_smallDistance_withinOneSecond_drops() {
        gate.shouldSend(0, LampSendGate.Candidate(2, 100, false))
        assertFalse(gate.shouldSend(500, LampSendGate.Candidate(2, 105, false)))
    }

    @Test
    fun sameIcon_largeDistance_afterOneSecond_sends() {
        gate.shouldSend(0, LampSendGate.Candidate(2, 100, false))
        assertTrue(gate.shouldSend(1000, LampSendGate.Candidate(2, 120, false)))
    }

    @Test
    fun iconChange_sendsImmediately() {
        gate.shouldSend(0, LampSendGate.Candidate(2, 100, false))
        assertTrue(gate.shouldSend(100, LampSendGate.Candidate(3, 100, false)))
    }

    @Test
    fun forceArrived_bypassesThrottle() {
        gate.shouldSend(0, LampSendGate.Candidate(2, 100, false))
        assertTrue(
            gate.shouldSend(
                100,
                LampSendGate.Candidate(16, 0, arrived = true, force = true)
            )
        )
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampSendGateTest`

Expected: FAIL（类不存在）

- [ ] **Step 3: Write minimal implementation**

```kotlin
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
```

- [ ] **Step 4: Run test to verify it passes**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampSendGateTest`

Expected: PASS

- [ ] **Step 5: Commit**

跳过（无 git）。

---

### Task 3: 定位城市 + POI 按城市搜索

**Files:**
- Create: `app/src/main/java/com/ikari/ridelamp/LocatedPoint.kt`
- Modify: `app/src/main/java/com/ikari/ridelamp/OnceLocator.kt`
- Modify: `app/src/main/java/com/ikari/ridelamp/PoiSearcher.kt`
- Modify: `app/src/main/java/com/ikari/ridelamp/MainActivity.kt`（仅搜索/定位回调签名对齐；完整权限与 BLE 留 Task 5/6）

**Interfaces:**
- Consumes: 高德 `AMapLocation.city` / `province`
- Produces:
  - `data class LocatedPoint(val point: NaviLatLng, val city: String)`
  - `OnceLocator.locate(onResult: (Result<LocatedPoint>) -> Unit)`
  - `PoiSearcher.search(keyword: String, city: String, onResult: …)`

- [ ] **Step 1: Add `LocatedPoint`**

```kotlin
package com.ikari.ridelamp

import com.amap.api.navi.model.NaviLatLng

data class LocatedPoint(
    val point: NaviLatLng,
    val city: String
)
```

- [ ] **Step 2: Update `OnceLocator.locate` to return `LocatedPoint`**

成功分支改为：

```kotlin
val city = listOfNotNull(location.city, location.province)
    .map { it.trim().removeSuffix("市") }
    .firstOrNull { it.isNotEmpty() }
    .orEmpty()
Result.success(
    LocatedPoint(
        point = NaviLatLng(location.latitude, location.longitude),
        city = city
    )
)
```

回调类型改为 `(Result<LocatedPoint>) -> Unit`。

- [ ] **Step 3: Update `PoiSearcher`**

删除 `SEARCH_CITY = "北京"`。签名改为：

```kotlin
fun search(keyword: String, city: String, onResult: (Result<List<PoiChoice>>) -> Unit) {
    val query = PoiSearch.Query(keyword, "", city)
    // ...其余不变
}
```

- [ ] **Step 4: Fix `MainActivity` call sites**

- `startRide` 定位成功：`navigator.calculate(start.point, end, …)`，并 `cachedCity = start.city`（先加 `private var cachedCity: String = ""`）
- `searchPoi`：`searcher.search(keyword, cachedCity) { … }`；若 `cachedCity.isEmpty()`，在成功展示前/后 `setStatus` 可提示「未定位到城市，已按全国搜」（仅当结果返回且城市仍空时提示一次即可）

本 Task 暂不改 BLE；能编译即可。

- [ ] **Step 5: Compile check**

Run: `.\gradlew.bat :app:compileDebugKotlin`

Expected: BUILD SUCCESSFUL

- [ ] **Step 6: Commit**

跳过（无 git）。

---

### Task 4: LampBleConfig + LampState + LampBleClient

**Files:**
- Create: `app/src/main/java/com/ikari/ridelamp/LampBleConfig.kt`
- Create: `app/src/main/java/com/ikari/ridelamp/LampState.kt`
- Create: `app/src/main/java/com/ikari/ridelamp/LampBleClient.kt`
- Modify: `app/src/main/AndroidManifest.xml`

**Interfaces:**
- Consumes: `LampBleConfig` UUID/名称
- Produces:
  - `enum class LampState { NeedPermission, BluetoothOff, Scanning, Connecting, Connected, Reconnecting, Disconnected }`
  - `class LampBleClient(context: Context, private val onState: (LampState) -> Unit)`
  - `fun start()` / `fun stop()` / `fun write(bytes: ByteArray)`
  - `fun hasPermissions(context: Context): Boolean`（companion 或顶层，供 Activity 用）

- [ ] **Step 1: Add config and state**

`LampBleConfig.kt`:

```kotlin
package com.ikari.ridelamp

import java.util.UUID

object LampBleConfig {
    const val DEVICE_NAME_PREFIX = "RideLamp"
    val SERVICE_UUID: UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
    val WRITE_CHAR_UUID: UUID = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb")
}
```

`LampState.kt`:

```kotlin
package com.ikari.ridelamp

enum class LampState {
    NeedPermission,
    BluetoothOff,
    Scanning,
    Connecting,
    Connected,
    Reconnecting,
    Disconnected
}
```

- [ ] **Step 2: Add Manifest permissions**

在现有 permission 旁加入：

```xml
<uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30"/>
<uses-permission android:name="android.permission.BLUETOOTH_ADMIN" android:maxSdkVersion="30"/>
<uses-permission android:name="android.permission.BLUETOOTH_SCAN"/>
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT"/>
<uses-feature android:name="android.hardware.bluetooth_le" android:required="false"/>
```

- [ ] **Step 3: Implement `LampBleClient`**

要求（实现时按此行为，可用 Handler 主线程回调 `onState`）：

1. `start()`：无权限 → `NeedPermission`；adapter null/未开 → `BluetoothOff`；否则 `Scanning` 并 `startScan`，过滤名以 `DEVICE_NAME_PREFIX` 开头（ignoreCase）
2. 发现设备 → 停扫 → `Connecting` → `connectGatt`（`TRANSPORT_LE`）
3. `onServicesDiscovered` 找到 `WRITE_CHAR_UUID` → 保存 characteristic → `Connected`
4. `write`：仅当 Connected 且 char 非空时 `writeCharacteristic`；失败不改状态
5. 断线 / 连接失败：关闭 gatt → `Reconnecting` → 延迟后重新 `start()` 扫描；延迟序列 2000、4000、8000、之后 15000；`stop()` 取消重连
6. `stop()`：`stopped=true`，停扫、关 gatt、`Disconnected`

权限检查 helper：

```kotlin
fun hasBlePermissions(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
}
```

（可放在 `LampBleClient` companion。）

完整实现放在 `LampBleClient.kt`；注意在回调里检查 `stopped`，避免 destroy 后重连。

- [ ] **Step 4: Compile check**

Run: `.\gradlew.bat :app:compileDebugKotlin`

Expected: BUILD SUCCESSFUL

- [ ] **Step 5: Commit**

跳过（无 git）。

---

### Task 5: UI 灯状态 + strings

**Files:**
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/res/layout/activity_main.xml`

**Interfaces:**
- Consumes: `LampState`
- Produces: `@+id/tv_lamp_status`；字符串资源

- [ ] **Step 1: Add strings**

```xml
<string name="lamp_need_permission">灯：需授权</string>
<string name="lamp_bluetooth_off">灯：蓝牙未开</string>
<string name="lamp_scanning">灯：扫描中…</string>
<string name="lamp_connecting">灯：连接中…</string>
<string name="lamp_connected">灯：已连接</string>
<string name="lamp_reconnecting">灯：重连中…</string>
<string name="lamp_disconnected">灯：断开</string>
<string name="search_nationwide">未定位到城市，已按全国搜</string>
```

- [ ] **Step 2: Add `tv_lamp_status` to HUD card**

在 `activity_main.xml` 的 HUD `LinearLayout`（`bg_hud`）内、`hud_guidance` / `tv_status` **之上**加一行：

```xml
<TextView
    android:id="@+id/tv_lamp_status"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:layout_marginBottom="8dp"
    android:text="@string/lamp_disconnected"
    android:textColor="@color/text_secondary"
    android:textSize="13sp" />
```

- [ ] **Step 3: Commit**

跳过（无 git）。

---

### Task 6: 接线 MainActivity + RideNavigator

**Files:**
- Modify: `app/src/main/java/com/ikari/ridelamp/RideNavigator.kt`
- Modify: `app/src/main/java/com/ikari/ridelamp/MainActivity.kt`

**Interfaces:**
- Consumes: `LampBleClient.write`、`LampSendGate`、`LampProtocol`、`LocatedPoint`、`LampState`
- Produces: 完整功能闭环

- [ ] **Step 1: Update `RideNavigator`**

构造增加：

```kotlin
private val lamp: LampBleClient? = null
```

内部持有 `private val sendGate = LampSendGate()`。

新增私有方法：

```kotlin
private fun emitLamp(amapIconType: Int, meters: Int, arrived: Boolean, force: Boolean) {
    val client = lamp ?: return
    val now = SystemClock.elapsedRealtime()
    val candidate = LampSendGate.Candidate(amapIconType, meters, arrived, force)
    if (!sendGate.shouldSend(now, candidate)) return
    val bytes = if (arrived) {
        LampProtocol.arrivedPacket(meters)
    } else {
        LampProtocol.guidance(amapIconType, meters)
    }
    client.write(bytes)
}
```

在 `onNaviInfoUpdate`：`TurnGuidance` HUD 之后，若未到达图标则 `emitLamp(info.iconType, info.curStepRetainDistance, false, false)`；若到达图标则 `emitLamp(16, 0, true, true)`。

在 `showArrived()`：HUD 后 `emitLamp(16, 0, true, true)`。

在 `stop()`：`emitLamp(16, 0, true, true)` 再 `stopNavi` / 状态「已停止」。

构造调用处由 MainActivity 传入 `lamp`。

- [ ] **Step 2: Wire `MainActivity`**

1. 字段：`lampClient`、`cachedCity`
2. `onCreate`：创建 `LampBleClient { state -> runOnUiThread { showLampState(state) } }`；创建 `navigator` 时传入 `lampClient`
3. 权限：合并定位 + BLE（API 31+ 加 SCAN/CONNECT）；`onRequestPermissionsResult` 或 Activity Result 通过后调用 `bootstrapLampAndCity()`
4. `bootstrapLampAndCity()`：`lampClient.start()`；若有定位权限则 `locator.locate` 成功时 `cachedCity = it.city`
5. `showLampState(state)`：映射到 `binding.tvLampStatus` 字符串
6. `searchPoi`：用 `cachedCity`；空城市时结果回调里若仍空则 `setStatus(getString(R.string.search_nationwide))`（可与「找到 N 条」合并或优先显示搜到条数，全国提示可在搜索开始时显示）
7. `onDestroy`：`lampClient.stop()`

权限数组示例：

```kotlin
private fun requiredPermissions(): Array<String> {
    val list = mutableListOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        list += Manifest.permission.BLUETOOTH_SCAN
        list += Manifest.permission.BLUETOOTH_CONNECT
    }
    return list.toTypedArray()
}
```

启动时若缺权限则 request，并 `showLampState(NeedPermission)`；已有则直接 bootstrap。

- [ ] **Step 3: Run unit tests + compile**

Run:

```
.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampProtocolTest
.\gradlew.bat :app:testDebugUnitTest --tests com.ikari.ridelamp.LampSendGateTest
.\gradlew.bat :app:assembleDebug
```

Expected: 测试 PASS；assembleDebug SUCCESS

- [ ] **Step 4: Manual smoke（真机）**

- 拒蓝牙权限 → HUD 显示「灯：需授权」
- 开蓝牙无灯 → 「扫描中…」随后「重连中…」循环，App 不崩
- 搜索终点：有定位城市时不应再锁死北京；无城市提示全国搜
- 测试路线导航：logcat 可对 `LampProtocol.toHex` 打 log 验证节流（可选在 `emitLamp` 里 `Log.d("RideLamp", …)`）
- 点停止：应 force 发 arrived 包

- [ ] **Step 5: Commit**

跳过（无 git）。

---

## Spec coverage checklist

| Spec 要求 | Task |
|-----------|------|
| 可配置 UUID/设备名 | Task 4 |
| 自动扫连 + 重连退避 | Task 4 |
| 导航节流发灯 | Task 2 + 6 |
| 到达/停止 arrived 包 | Task 1 + 6 |
| HUD 连接状态 | Task 5 + 6 |
| 定位城市 POI | Task 3 |
| Manifest BLE 权限 | Task 4 |
| 错误不崩溃 | Task 4 + 6 |

## Self-review notes

- 无 TBD；节流规则与 spec 一致
- `OnceLocator` 签名统一为 `LocatedPoint`，`MainActivity` / 导航起点均用 `.point`
- 无 git，Commit 步骤全部跳过
