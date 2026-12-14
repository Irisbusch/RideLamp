# RideLamp

夜间骑行导航 App：高德骑行导航 + BLE 投影灯控。

包名：`com.ikari.ridelamp`  
语言：Kotlin + ViewBinding  
最低系统：Android 8.0（API 26）

## 功能

- **空闲地图预览**：打开主界面即显示高德底图，定位成功后居中当前位置
- **城市 POI 搜索**：起点 / 终点搜索与列表选点
- **骑行导航**：真机 GPS 导航；可用「测试路线」模拟器试跑；前台服务保活
- **沉浸导航 UI**：导航中隐藏选点栏，地图尽量全屏；顶部转向 HUD + 底部胶囊栏（退出 / 剩余时间距离红绿灯 ETA / 路线全览）
- **路线展示**：蓝底白箭头纹理；跟车时按车标投影裁掉已走路段；全览拟合整条路径
- **BLE 灯控**：固定 4 字节协议；自动扫描连接；到达后 clear
- **设置**：手套大触控、导航强制横屏、屏幕常亮
- **灯调试页**：手动发送左转 / 右转 / 直行 / 到达

## 工程结构

```
app/src/main/java/com/ikari/ridelamp/
  MainActivity.kt          # 主界面、地图预览、沉浸导航、路线叠加
  RideNavigator.kt         # 高德算路 / 导航 / 定位回调
  LampBleClient.kt         # BLE 连接与写入
  LampProtocol.kt          # 4 字节灯控协议
  TurnGuidance.kt          # 转向文案与 HUD 数据
  PoiSearcher.kt           # POI 搜索
  OnceLocator.kt           # 单次定位
  NaviForegroundService.kt # 导航前台服务
  SettingsActivity.kt      # 设置
  LampDebugActivity.kt     # 灯调试
  RidePrefs.kt             # SharedPreferences
```

设计与实现笔记见 `docs/superpowers/`。

## 环境配置

1. 安装 Android Studio / SDK，JDK 11+。
2. 复制密钥模板并填写本地配置（**勿提交** `local.properties`）：

```bash
copy local.properties.example local.properties
```

在 `local.properties` 中设置：

```properties
sdk.dir=C:\\Users\\YOU\\AppData\\Local\\Android\\Sdk
AMAP_API_KEY=你的高德Key
```

3. 高德开放平台控制台：
   - 包名：`com.ikari.ridelamp`
   - Debug SHA1（本机示例，以你本机签名为准）：

```
96:98:6E:45:D1:04:CC:44:2F:D5:1C:DB:53:F5:1B:89:C2:04:8E:F7
```

   - 启用 Android 地图 / 定位 / 导航 / 搜索等相关服务  
   - Key 绑错包名或 SHA1 会出现鉴权失败（如 MD5 / error 22）

4. BLE：当前 UUID 可能仍是占位，真机灯需换成实际服务 / 特征 UUID。协议约定保持 **4 字节**。

## 构建

Windows：

```bat
gradlew.bat :app:assembleDebug
```

或在 Android Studio 中 Sync + Run。

Debug APK：`app/build/outputs/apk/debug/app-debug.apk`

## 真机自测（摘要）

清单全文：`docs/superpowers/checklists/device-smoke.md`

- 冷启动有底图；有定位权限时相机靠近当前位置
- 搜索列表盖在地图上
- 开始导航：全屏地图 + 转向 HUD + 底部胶囊栏
- 全览：整条路径可见；再点回跟车
- 跟车：蓝底白箭头路线，走过的路随车标裁掉
- 停止导航：恢复选点界面
- BLE 扫描 / 连接 / 调试页发包

## 技术依赖

- 高德：`com.amap.api:navi-3dmap-location-search`（导航 + 3D 地图 + 定位 + 搜索合一，避免重复类冲突）
- AndroidX AppCompat / Material / RecyclerView / Activity KTX

## 许可与隐私

使用高德 SDK 需同意其开放平台服务协议与隐私政策，并在应用内完成隐私合规同意（见 `AmapPrivacy`）。
