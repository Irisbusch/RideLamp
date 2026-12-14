# RideLamp 精品消费电子风 UI 精修

日期：2026-12-13  
状态：待确认后实现  
范围：方案 1 — 仅资源层 / 布局视觉；不改业务逻辑与控件 id

## 目标

在现有信息结构上提升「高级配件 App」质感：磨砂卡片、柔和层次、精致圆角与字重。

## 非目标

- 不重排主流程（顶栏 → 起终点 → 列表 → 按钮 → HUD）
- 不改 `MainActivity` / BLE / 导航业务（除非为绑定灯状态色点等极小 UI 辅助）
- 不加地图、不加新页面
- 不做重阴影 / 紫渐变 / 发光堆叠

## 色板

| Token | Hex | 用途 |
|-------|-----|------|
| `bg` | `#0A0B0C` | 窗口背景 |
| `grouped` | `#1A1C1E` | 主卡片底 |
| `surface` | `#222528` | 次级按钮 / 表面 |
| `separator` | `#2A2D31` | 分割线 / 描边 |
| `stroke` | `#33363B` | 卡片描边（可新建） |
| `lime` | `#B8F000` | 主强调 |
| `lime_dim` | `#33B8F000` | ripple / 弱强调 |
| `text_primary` | `#F5F5F7` | 主文字 |
| `text_secondary` | `#9A9AA2` | 次文字 |
| `text_muted` | `#6B6B73` | hint / 弱 |
| `ios_red` / stop | `#FF5A4F` | 停止 |

## 形体与间距

- 屏边距：`20dp`
- 卡片圆角：`20dp`（`card_radius`）
- 主按钮圆角：`18dp`（`button_radius`）
- 块间距：搜索卡与列表 `14dp`；按钮区与 HUD `16dp`
- 行高：搜索行 `56dp`
- 卡片：`bg_grouped` / `bg_hud` 改为「底色 + 1dp 描边」；可用极轻垂直渐变模拟磨砂，**无 elevation 重影**

## 组件

### 顶栏
- 图标略大或保持 44dp；标题 26–28sp medium；副标题 12–13sp secondary
- 可加极弱字距，保持品牌「RideLamp」清晰

### 起终点卡
- 磨砂 grouped 卡；图标 tint lime；搜索文字按钮保持 TextAction
- 分隔线缩进与图标对齐

### POI 列表
- 同卡片语汇；item 行距略松；标题 medium 感（字重）

### 主按钮
- 「开始导航」：满宽 lime，圆角 18，字 medium，无 elevation
- 「测试路线」：surface 底
- 「停止」：surface 底 + 柔红字

### HUD
- 独立磨砂卡；灯状态行：左侧 6–8dp 圆点（颜色随状态：已连接=lime，重连/扫描=muted 或弱 lime，断开/需授权=muted/红弱）
- 转向：lime、~36sp medium；距离：primary、~36sp light
- 道路 / 剩余：15sp / 13sp 层次不变

## 实现文件（预估）

- `colors.xml`、`dimens.xml`、`themes.xml`
- `bg_grouped.xml`、`bg_hud.xml`、`bg_poi_item.xml`、可选 `bg_card_stroke.xml`
- `activity_main.xml`、`item_poi.xml`
- 可选：`MainActivity.showLampState` 微调圆点颜色（若加 `view` 色点）
- `strings` 一般不动

## 验收

- 深色精品电子气质，非默认 Material 灰紫风
- 夜间可读；主 CTA 与 HUD 仍是视觉焦点
- 现有功能与 id 不变；编译通过
