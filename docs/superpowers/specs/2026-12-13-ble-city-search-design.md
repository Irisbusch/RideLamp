# RideLamp: BLE 发灯 + 定位城市 POI 搜索

日期：2026-12-13  
状态：待用户确认后实现  
范围：方案 1（轻量回调式，扩展现有单 Activity 结构）

## 目标

1. App 启动后自动 BLE 扫描并连接投影灯；断线自动重连。
2. 导航更新时按协议组包写入灯；节流发送。
3. 到达与停止导航均发送 `arrived=true` 包。
4. HUD 旁展示灯连接状态：已连接 / 断开 / 重连中 / 需授权。
5. POI 搜索使用定位得到的城市，不再写死「北京」。

## 非目标（本次不做）

- 真实 GPS 导航模式切换
- 地图视图
- 前台 Service
- 设备选择列表 / 手动选灯
- 改动灯固件协议字段定义（沿用现有 `LampProtocol`）

## 决策摘要

| 项 | 选择 |
|----|------|
| 架构 | 方案 1：`LampBleClient` + 现有类扩展 |
| UUID / 设备名 | 代码内可配置占位常量（`LampBleConfig`） |
| 清空指令 | 与到达相同：`arrived=true` 包 |
| 连接交互 | 启动自动扫连第一个匹配设备；断线自动重连 |
| 搜索城市 | 定位城市；失败则城市传 `""`（全国）并提示 |

## 架构

```
MainActivity
  ├─ OnceLocator          → 定位坐标 + 城市名
  ├─ PoiSearcher          → 按城市搜 POI
  ├─ RideNavigator        → 导航 HUD + 调 LampBleClient 发灯
  └─ LampBleClient        → 扫 / 连 / 写 / 重连
        └─ LampBleConfig  → 设备名前缀、Service/Char UUID
        └─ LampProtocol   → 组包
```

## 组件设计

### `LampBleConfig`

可改常量（实现时用明确占位值，便于日后替换）：

- `DEVICE_NAME_PREFIX`：如 `"RideLamp"`
- `SERVICE_UUID`：占位 UUID
- `WRITE_CHAR_UUID`：占位 UUID

### `LampBleClient`

对外 API：

- `start()`：开始扫描并尝试连接
- `stop()`：停止扫描/重连，断开
- `write(bytes: ByteArray)`：已连接则可写；未连接则丢弃（不排队暴增）
- `onState: (LampState) -> Unit`

状态枚举：`NeedPermission` | `Scanning` | `Connecting` | `Connected` | `Reconnecting` | `Disconnected` | `BluetoothOff`

行为：

- 扫描过滤：广播名以 `DEVICE_NAME_PREFIX` 开头（大小写不敏感）
- 连上第一个匹配设备后停止扫描
- 发现 Service / 可写 Characteristic 后进入 `Connected`
- 断线进入 `Reconnecting`，指数退避重扫：2s → 4s → 8s，封顶 15s
- `onDestroy` / Activity 销毁时 `stop()`

权限（Manifest + 运行时）：

- `BLUETOOTH` / `BLUETOOTH_ADMIN`（旧版兼容按需）
- Android 12+：`BLUETOOTH_SCAN`（可带 `neverForLocation` 若适用）、`BLUETOOTH_CONNECT`
- 已有定位权限继续用于定位与（若系统要求）扫描辅助

### `LampProtocol`

保留现有 4 字节包：`[icon, metersHi, metersLo, flags]`。

- 导航中：`arrived=false`
- 到达 / 停止：`arrived=true`（同一包语义）
- 可增加便捷方法：`guidance(...)`、`arrivedPacket()`，避免调用方手填

### 发灯节流（在 `RideNavigator` 内）

规则（明确）：

1. 图标变化或 `arrived` 变化 → **立即发送**
2. 否则：距上次成功发送不足 **1 秒** → 丢弃本次
3. 否则：距离相对上次已发送值变化 **&lt; 10m** → 丢弃；**≥ 10m** → 发送

到达与停止：强制立即发 `arrived=true`，不受上述 2/3 条挡住。

### `OnceLocator`

- 定位成功回调扩展为：坐标 + `city`（优先 `city`，空则用 `city`/`province` 中可用字段；高德 `AMapLocation.city`）
- 现有只返回 `NaviLatLng` 的调用点改为可拿城市；或新增 `locateDetailed` 避免破坏过宽

### `PoiSearcher`

- `search(keyword, city, onResult)`：`city` 来自最近一次定位
- `city` 为空时传 `""`（全国检索）
- 去掉硬编码 `"北京"`

### `MainActivity` / UI

- 启动：请求定位 + BLE 权限 → 通过后定位一次缓存城市；`LampBleClient.start()`
- HUD 区域旁增加灯状态文案（如 `tv_lamp_status`）：映射 `LampState` →「已连接」「断开」「重连中…」「需授权」「蓝牙未开」「扫描中…」
- 将 `LampBleClient` 注入 `RideNavigator`（构造参数或 setter），在导航回调中发灯
- `btn_stop` / 到达：发 arrived 包
- 搜索前若尚无城市且有定位权限：可先定位再搜；若用户急搜且无城市，直接全国搜并提示

## 错误处理

- BLE 初始化失败 / 适配器 null：状态 `BluetoothOff` 或断开文案，不崩溃
- 写特征失败：保持已连接，下一次导航更新再试
- 定位失败：导航仍可用（手动选起点）；搜索走全国 + 提示
- 权限拒绝：灯状态「需授权」；搜索/导航沿用现有定位权限提示逻辑

## 测试要点

- 无灯时：扫描/重连状态循环正常，导航 HUD 仍可用
- 改 `LampBleConfig` 常量后可重编对接真灯
- 同转向连续更新：写入频率受节流限制
- 停止导航：发出 arrived 包（可在 debug log 打 hex）
- 定位在非北京城市：POI 搜索 city 参数为该城市
- 定位失败：搜索不崩溃，提示全国搜

## 文件改动预估

| 文件 | 动作 |
|------|------|
| `LampBleConfig.kt` | 新增 |
| `LampBleClient.kt` | 新增 |
| `LampProtocol.kt` | 小扩展 |
| `RideNavigator.kt` | 接发灯 + 节流 |
| `OnceLocator.kt` | 返回城市 |
| `PoiSearcher.kt` | 城市参数 |
| `MainActivity.kt` | 权限、连灯、状态、搜前城市 |
| `activity_main.xml` / `strings.xml` | 灯状态 UI |
| `AndroidManifest.xml` | BLE 权限 |

## 占位配置（实现默认值）

```
DEVICE_NAME_PREFIX = "RideLamp"
SERVICE_UUID       = 0000fff0-0000-1000-8000-00805f9b34fb
WRITE_CHAR_UUID    = 0000fff1-0000-1000-8000-00805f9b34fb
```

（标准 16-bit 风格占位，便于日后整段替换。）
