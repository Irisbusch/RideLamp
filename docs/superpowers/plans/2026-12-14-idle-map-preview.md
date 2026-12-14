# Idle Map Preview Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Show a live Amap base map with current-location centering on the main screen before navigation starts, switching to the existing `AMapNaviView` only while navigating.

**Architecture:** Keep the middle `FrameLayout` stack. Add a preview `MapView` under the existing `AMapNaviView` and POI list. Idle/search show the preview map; navigating hides it and shows `AMapNaviView`. Location centering reuses `OnceLocator`.

**Tech Stack:** Kotlin, ViewBinding, Amap `navi-3dmap-location-search` (`com.amap.api.maps.MapView` + `AMap`), existing `OnceLocator` / `MainActivity` lifecycle.

**Spec:** `docs/superpowers/specs/2026-12-14-idle-map-preview-design.md`

## Global Constraints

- Package: `com.ikari.ridelamp`
- Do not change BLE protocol, RideNavigator route/navi APIs, or settings prefs semantics
- No start/end markers, continuous follow-mode, or custom map styles in this plan
- Do not force location permission solely for preview; request remains on-demand as today
- Workspace may have no git repo: skip commit steps if `git status` fails
- Verify with `.\gradlew.bat assembleDebug` (Windows)

## File map

| File | Role |
|------|------|
| `app/src/main/res/layout/activity_main.xml` | Add `MapView`; default visibility |
| `app/src/main/java/com/ikari/ridelamp/MainActivity.kt` | Preview init, locate-center, dual-map lifecycle, UI switching |
| `docs/superpowers/checklists/device-smoke.md` | Optional: add idle-map smoke lines if editing checklist |

No new classes required for v1 (keep logic in `MainActivity` to match current style).

---

### Task 1: Layout — preview MapView under navi view

**Files:**
- Modify: `app/src/main/res/layout/activity_main.xml` (FrameLayout ~166–189)

**Interfaces:**
- Produces: View id `map_preview` (`com.amap.api.maps.MapView`), default `visible`
- Produces: `navi_view` default remains hidden until navigating (`gone`)

- [ ] **Step 1: Insert MapView as bottom layer**

In `activity_main.xml`, inside the middle `FrameLayout`, put `MapView` **before** `AMapNaviView` so z-order is: map → navi → list.

Replace the FrameLayout children block with:

```xml
    <FrameLayout
        android:layout_width="match_parent"
        android:layout_height="0dp"
        android:layout_marginTop="@dimen/block_gap"
        android:layout_weight="1">

        <com.amap.api.maps.MapView
            android:id="@+id/map_preview"
            android:layout_width="match_parent"
            android:layout_height="match_parent" />

        <com.amap.api.navi.AMapNaviView
            android:id="@+id/navi_view"
            android:layout_width="match_parent"
            android:layout_height="match_parent"
            android:visibility="gone" />

        <androidx.recyclerview.widget.RecyclerView
            android:id="@+id/rv_results"
            android:layout_width="match_parent"
            android:layout_height="match_parent"
            android:background="@drawable/bg_grouped"
            android:clipToPadding="false"
            android:overScrollMode="ifContentScrolls"
            android:paddingTop="@dimen/space_2"
            android:paddingBottom="@dimen/space_2"
            android:scrollbars="none"
            android:visibility="gone" />
    </FrameLayout>
```

Keep surrounding header / search / buttons / HUD unchanged.

- [ ] **Step 2: Compile resources**

Run: `.\gradlew.bat :app:compileDebugKotlin`

Expected: SUCCESS (or only pre-existing unrelated warnings). Binding must expose `mapPreview`.

- [ ] **Step 3: Commit (skip if no git)**

```bash
git add app/src/main/res/layout/activity_main.xml
git commit -m "feat: add idle MapView under navi stack"
```

---

### Task 2: MainActivity — dual map lifecycle + navigating switch

**Files:**
- Modify: `app/src/main/java/com/ikari/ridelamp/MainActivity.kt`

**Interfaces:**
- Consumes: `binding.mapPreview`, `binding.naviView`
- Produces: `private var previewMap: AMap? = null`
- Produces: `private fun setupPreviewMap(savedInstanceState: Bundle?)`
- Produces: updated `setNavigatingUi(active: Boolean)` that toggles preview vs navi
- Produces: lifecycle forwarding for both views; only the visible map gets `onResume`

- [ ] **Step 1: Add imports and field**

Near other imports / fields:

```kotlin
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.MyLocationStyle
```

```kotlin
private var previewMap: AMap? = null
```

- [ ] **Step 2: Setup preview map after navi view setup**

In `onCreate`, keep `setupNaviView(savedInstanceState)` then call `setupPreviewMap(savedInstanceState)`.

```kotlin
private fun setupPreviewMap(savedInstanceState: Bundle?) {
    binding.mapPreview.onCreate(savedInstanceState)
    val map = binding.mapPreview.map ?: return
    previewMap = map
    map.uiSettings.isZoomControlsEnabled = false
    map.uiSettings.isRotateGesturesEnabled = true
    val style = MyLocationStyle().apply {
        myLocationType(MyLocationStyle.LOCATION_TYPE_LOCATION_ROTATE_NO_CENTER)
        interval(2000)
        showMyLocation(true)
    }
    map.myLocationStyle = style
    map.isMyLocationEnabled = hasLocationPermission()
}
```

- [ ] **Step 3: Rewrite `setNavigatingUi` visibility**

```kotlin
private fun setNavigatingUi(active: Boolean) {
    navigatingUi = active
    if (active) {
        binding.mapPreview.onPause()
        binding.mapPreview.visibility = View.GONE
        binding.naviView.visibility = View.VISIBLE
        binding.naviView.onResume()
        hideResults()
        if (prefs.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (prefs.forceLandscape) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    } else {
        binding.naviView.onPause()
        binding.naviView.visibility = View.GONE
        binding.mapPreview.visibility = View.VISIBLE
        binding.mapPreview.onResume()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        centerPreviewOnUser()
    }
}
```

Do **not** leave the middle area blank when idle: preview stays `VISIBLE`.

- [ ] **Step 4: Dual lifecycle**

```kotlin
override fun onResume() {
    super.onResume()
    if (navigatingUi) {
        binding.naviView.onResume()
        setNavigatingUi(true)
    } else {
        binding.mapPreview.onResume()
    }
    applyGloveMode()
}

override fun onPause() {
    if (navigatingUi) {
        binding.naviView.onPause()
    } else {
        binding.mapPreview.onPause()
    }
    super.onPause()
}

override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    binding.mapPreview.onSaveInstanceState(outState)
    binding.naviView.onSaveInstanceState(outState)
}

override fun onDestroy() {
    lampClient.stop()
    locator.release()
    navigator.destroy()
    binding.naviView.onDestroy()
    binding.mapPreview.onDestroy()
    previewMap = null
    super.onDestroy()
}
```

Note: both views share one `savedInstanceState` bundle (Amap common pattern). If either SDK complains, prefer saving only the visible view; document in PR notes.

- [ ] **Step 5: Build**

Run: `.\gradlew.bat :app:assembleDebug`

Expected: BUILD SUCCESSFUL

- [ ] **Step 6: Commit (skip if no git)**

```bash
git add app/src/main/java/com/ikari/ridelamp/MainActivity.kt
git commit -m "feat: wire preview MapView lifecycle and nav switch"
```

---

### Task 3: Center preview on current location

**Files:**
- Modify: `app/src/main/java/com/ikari/ridelamp/MainActivity.kt`

**Interfaces:**
- Consumes: `OnceLocator.locate`, `previewMap`, `hasLocationPermission()`
- Produces: `private fun centerPreviewOnUser()`
- Produces: call sites — after preview setup (if permitted), permission grant, end of navigation (`setNavigatingUi(false)`)

- [ ] **Step 1: Implement centering helper**

```kotlin
private fun centerPreviewOnUser() {
    if (!hasLocationPermission()) return
    val map = previewMap ?: return
    map.isMyLocationEnabled = true
    locator.locate { result ->
        runOnUiThread {
            if (isDestroyed || navigatingUi) return@runOnUiThread
            result.fold(
                onSuccess = { located ->
                    cachedCity = located.city
                    val target = LatLng(located.point.latitude, located.point.longitude)
                    map.animateCamera(CameraUpdateFactory.newLatLngZoom(target, 16f))
                },
                onFailure = {
                    // Keep base map; do not block search/navi
                    if (!navigatingUi) {
                        setStatus("定位失败：${it.message}")
                    }
                }
            )
        }
    }
}
```

- [ ] **Step 2: Call after preview setup**

At end of `setupPreviewMap`:

```kotlin
if (hasLocationPermission()) {
    centerPreviewOnUser()
}
```

Also extend `bootstrapCityLocate()` or permission success path:

In `REQUEST_LOCATION` success branch, after `bootstrapCityLocate()`, call `centerPreviewOnUser()`.

`setNavigatingUi(false)` already calls `centerPreviewOnUser()` from Task 2.

- [ ] **Step 3: Build**

Run: `.\gradlew.bat :app:assembleDebug`

Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Commit (skip if no git)**

```bash
git add app/src/main/java/com/ikari/ridelamp/MainActivity.kt
git commit -m "feat: center idle map on current location"
```

---

### Task 4: Device / manual verification checklist

**Files:**
- Optional modify: `docs/superpowers/checklists/device-smoke.md` (append idle-map bullets)

**Interfaces:**
- Consumes: Tasks 1–3 behavior

- [ ] **Step 1: Run assembleDebug once more**

Run: `.\gradlew.bat :app:assembleDebug`

Expected: BUILD SUCCESSFUL

- [ ] **Step 2: Manual smoke (device or emulator with Amap key)**

Checklist (from spec):

1. Cold start main UI → middle shows Amap tiles (not empty/blank)
2. With location permission → camera near current position
3. Search POI → list overlays map; after pick/hide → map still visible
4. Start navigation → `AMapNaviView` + HUD as before
5. Stop navigation → preview map returns and recenters when possible
6. BLE / settings / search flows still work

If Key/package/SHA1 misconfigured, tiles may fail (error 22) — that is console config, not this feature.

- [ ] **Step 3: Commit checklist only if edited (skip if no git)**

```bash
git add docs/superpowers/checklists/device-smoke.md
git commit -m "docs: add idle map preview smoke checks"
```

---

## Spec coverage self-check

| Spec requirement | Task |
|------------------|------|
| Idle base map on launch | Task 1 + 2 |
| My location + center when permitted | Task 3 |
| POI list overlays map | Task 1 (z-order; existing list code) |
| Nav shows AMapNaviView | Task 2 `setNavigatingUi(true)` |
| Stop returns to preview + recenter | Task 2 + 3 |
| Dual lifecycle / pause hidden map | Task 2 |
| No markers / continuous follow / styles | Global constraints |
| Locate failure keeps map | Task 3 `onFailure` |
| Acceptance 1–6 | Task 4 |
