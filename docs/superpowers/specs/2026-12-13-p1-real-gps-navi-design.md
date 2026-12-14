# P1：真实 GPS 导航 + 弱信号 / 偏航 + 前台服务

日期：2026-12-13  
状态：待用户确认后实现  
范围：方案 1 — 轻量扩展 `RideNavigator` + 新增前台服务

## 目标

1. 「开始导航」走真实 GPS 导航（`NaviType.GPS = 1`）。
2. 「测试路线」仍走模拟导航（`NaviType.EMULATOR = 2`）。
3. GPS 弱信号时提示，恢复后清除弱信号提示。
4. 偏航触发重算时提示；算路成功后恢复正常导航 HUD。
5. 导航进行中启动前台服务，降低息屏被系统杀死的概率；停止/到达/销毁时结束服务。

## 非目标（本批不做）

- 地图 / 路线概览 UI
- 横屏、手套模式、常亮开关（P2）
- 灯协议校验和 / 调试页（P3）
- Key 外置、权限按需重构（P4）
- 改 BLE / 城市搜索逻辑（除非为状态文案接线）

## 架构

```
MainActivity
  └─ RideNavigator
        ├─ startNavi(GPS | EMULATOR) 按入口选择
        ├─ onGpsSignalWeak / onReCalculateRouteForYaw → onStatus 或专用回调
        └─ NaviSession 开始/结束 → NaviForegroundService start/stop
```

## 组件

### `RideNavigator`

- 内部记住本次是否模拟：`useEmulator: Boolean`
  - `calculate(...)` → `useEmulator = false`，算路成功后 `startNavi(NaviType.GPS)`（或字面量 `1`）
  - `startTestRoute()` → `useEmulator = true`，算路成功后 `startNavi(NaviType.EMULATOR)`（或 `2`）
- 优先使用 `com.amap.api.navi.enums.NaviType`（若依赖中存在）；否则常量 `GPS=1` / `EMULATOR=2`
- 覆盖 / 实现：
  - `onGpsSignalWeak(weak: Boolean)`：`weak==true` → 状态「GPS 信号弱」；`false` → 若仍在导航可设「导航中」或不清 HUD（见下）
  - `onReCalculateRouteForYaw()` → 「偏航，正在重算…」
  - 现有 `onCalculateRouteSuccess`：若正在导航中的偏航重算，提示「重算成功」后继续；首次算路仍「算路成功，距离…」再 `startNavi`
- 导航会话边界：
  - 首次成功 `startNavi` 后 → 请求启动前台服务
  - `stop()` / `onArriveDestination` / `destroy()` → 停止前台服务
- 弱信号与 HUD：弱信号用 `onStatus`（会切到状态文案区）；恢复时若未到达，可用简短「GPS 已恢复」或回到空闲导航提示，不强制打断已有 `onHud` 显示逻辑——以 `onStatus` 短暂提示即可，下一次 `onNaviInfoUpdate` 会再刷 HUD

### `NaviForegroundService`

- `ForegroundService`（或 `Service` + `startForeground`）
- 通知渠道：`navi`，名称如「导航」
- 通知文案：标题 `RideLamp`，内容 `导航进行中`
- `startForeground` 类型：Android 10+ 使用 `FOREGROUND_SERVICE_TYPE_LOCATION`（API 29+ / 34 按 manifest 声明）
- API：
  - `companion start(context)` / `stop(context)`
  - 幂等：重复 start 不崩；未运行时 stop 安全
- Manifest：
  - `FOREGROUND_SERVICE`
  - `FOREGROUND_SERVICE_LOCATION`（API 34）
  - `service` 声明 `foregroundServiceType="location"`
  - 已有定位权限足够启动 location 型前台服务；不在本批强求「后台定位」权限（P4）

### `MainActivity` / 字符串

- 新增 strings：弱信号、偏航重算、GPS 恢复、前台通知文案等
- 一般只需 `RideNavigator` 回调已有 `onStatus`；若 service 需从 Activity 启停，由 `RideNavigator` 通过 `Context` 调用 `NaviForegroundService`

### 权限与安全

- GPS 导航前：已有 `requireLocation`；不新增蓝牙耦合
- 前台服务失败（如权限）：捕获并 `onStatus` 提示，导航仍尽量继续

## 行为表

| 入口 | 算路成功后 |
|------|------------|
| 开始导航 | `startNavi(GPS)` + 前台服务 |
| 测试路线 | `startNavi(EMULATOR)` + 前台服务（模拟也保活，便于调试） |
| 停止 | `stopNavi` + 停服务 + 现有 arrived 灯包 |
| 到达 | HUD 到达 + 停服务 |
| GPS 弱 | 状态提示 |
| 偏航 | 状态「偏航，正在重算…」；SDK 自行重算 |

## 文件预估

| 文件 | 动作 |
|------|------|
| `RideNavigator.kt` | 改 startNavi 模式、弱信号/偏航、启停服务 |
| `NaviForegroundService.kt` | 新增 |
| `AndroidManifest.xml` | 服务 + FGS 权限 |
| `strings.xml` | 文案 |
| 可选 `NaviType` 常量对象 | 若不用 SDK enum |

## 测试要点

- 开始导航：log / 行为为 GPS（室外）；室内可能弱信号提示
- 测试路线：仍为模拟推进 HUD
- 点停止：通知消失
- 偏航（实走）：出现重算文案
- 息屏一段时间后回到 App：进程尽量仍在（视 ROM；服务是尽力）

## 验收

- 「开始导航」不再使用 mode=2
- 「测试路线」仍为模拟
- 弱信号 / 偏航有可见提示
- 导航中有前台通知；结束后通知消失
