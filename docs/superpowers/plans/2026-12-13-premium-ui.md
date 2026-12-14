# Premium UI Refresh Implementation Plan

**Goal:** Apply 精品消费电子 visual system to RideLamp without changing business logic or view IDs.

**Approach:** Resource + layout polish only (colors, dimens, drawables, themes, activity_main, item_poi; optional lamp status dot in MainActivity).

## Tasks

1. Update `colors.xml` / `dimens.xml` per spec
2. Refresh `bg_grouped`, `bg_hud`, `bg_poi_item` (+ stroke/frost drawables)
3. Update `themes.xml` button radii / surfaces
4. Polish `activity_main.xml` + `item_poi.xml` spacing/type; add lamp status dot view
5. Wire lamp status dot color in `MainActivity.showLampState` (UI-only)
6. `assembleDebug` verify
