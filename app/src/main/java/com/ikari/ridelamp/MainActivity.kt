package com.ikari.ridelamp

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.LinearLayoutManager
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.model.BitmapDescriptor
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.MyLocationStyle
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import com.amap.api.navi.AMapNaviViewOptions
import com.amap.api.navi.enums.AMapNaviViewShowMode
import com.amap.api.navi.model.AMapNaviPath
import com.amap.api.navi.model.NaviLatLng
import com.amap.api.navi.model.RouteOverlayOptions
import com.ikari.ridelamp.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var navigator: RideNavigator
    private lateinit var locator: OnceLocator
    private lateinit var searcher: PoiSearcher
    private lateinit var poiAdapter: PoiAdapter
    private lateinit var lampClient: LampBleClient
    private lateinit var lampPickAdapter: LampPickAdapter
    private lateinit var prefs: RidePrefs
    private var lampPickerVisible = false
    private var pendingLampPicker = false
    private var lampClientActive = false

    private val poiResults = mutableListOf<PoiChoice>()
    private var startPoint: NaviLatLng? = null
    private var endPoint: NaviLatLng? = null
    private var startName: String = "当前位置"
    private var endName: String = ""
    private var pickingStart = false
    private var cachedCity: String = ""
    private var navigatingUi = false
    private var pendingCenterPreview = false
    private var showingOverview = false
    private var naviRoutePolyline: Polyline? = null
    private var routeArrowTexture: BitmapDescriptor? = null
    private var lastPathRetainMeters: Int = -1
    private var lastCarLatLng: LatLng? = null
    private var cachedRoutePoints: List<LatLng> = emptyList()
    private var previewMap: AMap? = null
    private var insetTop = 0
    private var insetBottom = 0
    private var insetSide = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemInsets()

        prefs = RidePrefs(this)
        AmapPrivacy.agree(this)
        locator = OnceLocator(this)
        searcher = PoiSearcher(this)
        lampClient = LampBleClient(
            this,
            prefs,
            onState = { state -> runOnUiThread { showLampState(state) } },
            onDevices = { items -> runOnUiThread { showLampPickItems(items) } },
            onNeedPick = { runOnUiThread { openLampPicker() } }
        )
        navigator = RideNavigator(
            this,
            lamp = lampClient,
            onStatus = { text -> runOnUiThread { showMessage(text) } },
            onHud = { hud -> runOnUiThread { showHud(hud) } },
            onNavigatingChanged = { active -> runOnUiThread { setNavigatingUi(active) } },
            onCarLocation = { coord ->
                runOnUiThread {
                    onCarMoved(LatLng(coord.latitude, coord.longitude))
                }
            }
        )

        setupNaviView(savedInstanceState)
        setupPreviewMap(savedInstanceState)
        applyGloveMode()

        poiAdapter = PoiAdapter(poiResults) { onPoiPicked(it) }
        binding.rvResults.layoutManager = LinearLayoutManager(this)
        binding.rvResults.adapter = poiAdapter
        binding.rvResults.itemAnimator = null
        binding.rvResults.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS

        lampPickAdapter = LampPickAdapter { item ->
            lampClient.connect(item.address, item.name)
            hideLampPicker()
        }
        binding.rvLampPick.layoutManager = LinearLayoutManager(this)
        binding.rvLampPick.adapter = lampPickAdapter
        binding.rowLampStatus.setOnClickListener { openLampPicker() }
        binding.btnNaviLamp.setOnClickListener { openLampPicker() }
        binding.btnLampPickClose.setOnClickListener { hideLampPicker() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (lampPickerVisible) {
                    hideLampPicker()
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
            UiMotion.openForward(this)
        }
        binding.btnSearchStart.setOnClickListener { searchPoi(start = true) }
        binding.btnSearchDest.setOnClickListener { searchPoi(start = false) }
        binding.etStart.onSearchAction { searchPoi(start = true) }
        binding.etDest.onSearchAction { searchPoi(start = false) }

        binding.btnNavi.setOnClickListener { requireLocation { startRide() } }
        binding.btnRoute.setOnClickListener {
            requireLocation {
                hideResults()
                navigator.startTestRoute()
            }
        }
        binding.btnStop.setOnClickListener { navigator.stop() }
        binding.btnNaviExit.setOnClickListener { navigator.stop() }
        binding.btnNaviOverview.setOnClickListener { toggleRouteOverview() }

        ensurePermissions()
    }

    private fun applySystemInsets() {
        insetSide = resources.getDimensionPixelSize(R.dimen.screen_padding)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            insetTop = bars.top
            insetBottom = bars.bottom
            applyRootPadding()
            insets
        }
    }

    private fun applyRootPadding() {
        val side = if (navigatingUi) 0 else insetSide
        val topExtra = if (navigatingUi) 0 else insetSide / 2
        val bottomExtra = if (navigatingUi) 0 else insetSide / 2
        binding.contentMain.updatePadding(
            left = side,
            top = insetTop + topExtra,
            right = side,
            bottom = insetBottom + bottomExtra
        )
        val pickPad = resources.getDimensionPixelSize(R.dimen.screen_padding)
        binding.panelLampPick.updatePadding(
            left = pickPad,
            top = insetTop + pickPad,
            right = pickPad,
            bottom = insetBottom + pickPad
        )
        val mapMargin = if (navigatingUi) 0 else resources.getDimensionPixelSize(R.dimen.block_gap)
        (binding.mapStage.layoutParams as? android.widget.LinearLayout.LayoutParams)?.let { lp ->
            lp.topMargin = mapMargin
            binding.mapStage.layoutParams = lp
        }
    }

    private fun setupNaviView(savedInstanceState: Bundle?) {
        binding.naviView.onCreate(savedInstanceState)
        val options = binding.naviView.viewOptions ?: AMapNaviViewOptions()
        options.isLayoutVisible = false
        options.isAutoDrawRoute = true
        options.isAutoLockCar = true
        options.isTrafficLine = true
        binding.naviView.viewOptions = options
        // start / end / car markers so overview can frame the whole path
        binding.naviView.setRouteMarkerVisible(true, true, true)
    }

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

    private fun setNavigatingUi(active: Boolean) {
        navigatingUi = active
        if (active) {
            binding.mapPreview.onPause()
            binding.mapPreview.visibility = View.GONE
            binding.naviView.visibility = View.VISIBLE
            binding.naviView.onResume()
            hideResults()
            binding.panelHeader.visibility = View.GONE
            binding.panelSearch.visibility = View.GONE
            binding.panelActions.visibility = View.GONE
            binding.panelIdleStatus.visibility = View.GONE
            binding.panelNaviPill.visibility = View.VISIBLE
            showingOverview = false
            applyRootPadding()
            binding.naviView.post { applyNaviShowMode(overview = false) }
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
            binding.panelHeader.visibility = View.VISIBLE
            binding.panelSearch.visibility = View.VISIBLE
            binding.panelActions.visibility = View.VISIBLE
            binding.panelIdleStatus.visibility = View.VISIBLE
            binding.panelNaviPill.visibility = View.GONE
            binding.panelTurnFloat.visibility = View.GONE
            clearNaviRoutePolyline()
            showingOverview = false
            lastPathRetainMeters = -1
            lastCarLatLng = null
            cachedRoutePoints = emptyList()
            applyRootPadding()
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (isFinishing || isDestroyed) {
                return
            }
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                binding.mapPreview.onResume()
                centerPreviewOnUser()
            } else {
                pendingCenterPreview = true
            }
        }
    }

    private fun toggleRouteOverview() {
        if (!navigatingUi) return
        if (showingOverview) {
            applyNaviShowMode(overview = false)
        } else {
            applyNaviShowMode(overview = true)
        }
    }

    private fun applyNaviShowMode(overview: Boolean) {
        val options = binding.naviView.viewOptions ?: AMapNaviViewOptions()
        options.isAutoDrawRoute = true
        options.isTrafficLine = true
        options.isAutoLockCar = !overview
        if (overview) {
            val path = navigator.currentPath()
            if (path == null || path.allLength <= 0) {
                setStatus("暂无路线可全览")
                return
            }
            val pad = dp(72)
            val routeOpts = options.routeOverlayOptions ?: RouteOverlayOptions()
            // Keep overview frame clear of top turn card / bottom pill.
            routeOpts.setRect(Rect(pad, dp(140), pad, dp(100)))
            options.routeOverlayOptions = routeOpts
            options.lockMapDelayed = 60_000L
            binding.naviView.viewOptions = options
            binding.naviView.setRouteMarkerVisible(true, true, true)
            // Stay in normal (non lock-car) mode; fit camera ourselves.
            // SDK DISPLAY_OVERVIEW often zooms to world when custom UI + ride path.
            binding.naviView.setShowMode(AMapNaviViewShowMode.SHOW_MODE_DEFAULT)
            ensureNaviRoutePolyline(path, forceFull = true)
            val fitted = fitCameraToPath(path)
            showingOverview = fitted
            if (!fitted) {
                setStatus("全览失败：路线坐标无效")
                options.isAutoLockCar = true
                binding.naviView.viewOptions = options
                binding.naviView.setShowMode(AMapNaviViewShowMode.SHOW_MODE_LOCK_CAR)
                showingOverview = false
            }
        } else {
            options.lockMapDelayed = 5_000L
            binding.naviView.viewOptions = options
            binding.naviView.setShowMode(AMapNaviViewShowMode.SHOW_MODE_LOCK_CAR)
            showingOverview = false
            ensureNaviRoutePolyline(navigator.currentPath(), forceFull = false)
        }
    }

    private fun onCarMoved(car: LatLng) {
        if (!navigatingUi) return
        lastCarLatLng = car
        if (!showingOverview) {
            ensureNaviRoutePolyline(navigator.currentPath(), forceFull = false)
        }
    }

    private fun fitCameraToPath(path: AMapNaviPath): Boolean {
        val map = binding.naviView.map ?: return false
        val bounds = pathBounds(path) ?: return false
        val left = dp(48)
        val right = dp(48)
        val top = dp(160)
        val bottom = dp(120)
        return try {
            map.animateCamera(
                CameraUpdateFactory.newLatLngBoundsRect(bounds, left, right, top, bottom)
            )
            true
        } catch (_: Exception) {
            try {
                map.moveCamera(
                    CameraUpdateFactory.newLatLngBoundsRect(bounds, left, right, top, bottom)
                )
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun pathBounds(path: AMapNaviPath): LatLngBounds? {
        val fromSdk = path.boundsForPath
        if (fromSdk != null && isReasonableBounds(fromSdk)) {
            return fromSdk
        }
        val builder = LatLngBounds.Builder()
        var count = 0
        path.coordList.orEmpty().forEach { point ->
            if (point.latitude != 0.0 || point.longitude != 0.0) {
                builder.include(LatLng(point.latitude, point.longitude))
                count++
            }
        }
        path.startPoint?.let {
            builder.include(LatLng(it.latitude, it.longitude))
            count++
        }
        path.endPoint?.let {
            builder.include(LatLng(it.latitude, it.longitude))
            count++
        }
        if (count == 0) return null
        return try {
            builder.build().takeIf { isReasonableBounds(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun isReasonableBounds(bounds: LatLngBounds): Boolean {
        val ne = bounds.northeast
        val sw = bounds.southwest
        if (ne.latitude == 0.0 && ne.longitude == 0.0 && sw.latitude == 0.0 && sw.longitude == 0.0) {
            return false
        }
        val latSpan = kotlin.math.abs(ne.latitude - sw.latitude)
        val lngSpan = kotlin.math.abs(ne.longitude - sw.longitude)
        // Reject empty or planet-sized bounds that produce a world map zoom.
        if (latSpan < 1e-6 && lngSpan < 1e-6) return false
        if (latSpan > 30 || lngSpan > 30) return false
        return true
    }

    private fun ensureNaviRoutePolyline(
        path: AMapNaviPath?,
        forceFull: Boolean = showingOverview
    ) {
        if (path == null || path.allLength <= 0) return
        val map = binding.naviView.map ?: return
        val allPoints = path.coordList.orEmpty()
            .filter { it.latitude != 0.0 || it.longitude != 0.0 }
            .map { LatLng(it.latitude, it.longitude) }
        if (allPoints.size < 2) return
        cachedRoutePoints = allPoints

        val points = if (forceFull || showingOverview) {
            allPoints
        } else {
            remainingRouteFromCar(allPoints, lastCarLatLng)
        }
        if (points.size < 2) return

        val texture = arrowRouteTexture()
        val existing = naviRoutePolyline
        if (existing != null) {
            existing.points = points
            existing.width = 30f
            existing.setCustomTexture(texture)
            return
        }
        naviRoutePolyline = map.addPolyline(
            PolylineOptions()
                .addAll(points)
                .width(30f)
                .zIndex(100f)
                .setUseTexture(true)
                .setCustomTexture(texture)
        )
    }

    /**
     * Cut the polyline at the closest projection of the car onto the path,
     * so passed road disappears in sync with the vehicle icon.
     */
    private fun remainingRouteFromCar(points: List<LatLng>, car: LatLng?): List<LatLng> {
        if (car == null || points.size < 2) return points
        var bestDist = Double.MAX_VALUE
        var bestIndex = 0
        var bestT = 0.0
        for (i in 0 until points.lastIndex) {
            val a = points[i]
            val b = points[i + 1]
            val projected = projectOnSegment(car, a, b)
            val d = segmentMeters(car, projected.point)
            if (d < bestDist) {
                bestDist = d
                bestIndex = i
                bestT = projected.t
            }
        }
        // Ignore wild GPS jumps far from the route.
        if (bestDist > 80.0) return points
        val a = points[bestIndex]
        val b = points[bestIndex + 1]
        val cut = LatLng(
            a.latitude + (b.latitude - a.latitude) * bestT,
            a.longitude + (b.longitude - a.longitude) * bestT
        )
        return listOf(cut) + points.subList(bestIndex + 1, points.size)
    }

    private data class Projection(val point: LatLng, val t: Double)

    private fun projectOnSegment(p: LatLng, a: LatLng, b: LatLng): Projection {
        val ax = a.longitude
        val ay = a.latitude
        val bx = b.longitude
        val by = b.latitude
        val px = p.longitude
        val py = p.latitude
        val abx = bx - ax
        val aby = by - ay
        val denom = abx * abx + aby * aby
        if (denom < 1e-14) return Projection(a, 0.0)
        val t = (((px - ax) * abx + (py - ay) * aby) / denom).coerceIn(0.0, 1.0)
        return Projection(LatLng(ay + aby * t, ax + abx * t), t)
    }

    private fun segmentMeters(a: LatLng, b: LatLng): Double {
        val latMid = Math.toRadians((a.latitude + b.latitude) * 0.5)
        val dx = Math.toRadians(b.longitude - a.longitude) * kotlin.math.cos(latMid) * 6_371_000.0
        val dy = Math.toRadians(b.latitude - a.latitude) * 6_371_000.0
        return kotlin.math.hypot(dx, dy)
    }

    private fun arrowRouteTexture(): BitmapDescriptor {
        routeArrowTexture?.let { return it }
        // Amap: texture UP (+Y) is travel direction. Tall tile → sparse arrows.
        val w = 64
        val h = 256
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(NAVI_ROUTE_BLUE)
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1565C0.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        canvas.drawLine(3f, 0f, 3f, h.toFloat(), edge)
        canvas.drawLine(w - 3f, 0f, w - 3f, h.toFloat(), edge)
        val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 8f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        // One upward chevron near the top of the tile → larger spacing when repeated.
        val cx = w / 2f
        val cy = 70f
        val chevron = Path().apply {
            moveTo(cx - 16f, cy + 14f)
            lineTo(cx, cy - 12f)
            lineTo(cx + 16f, cy + 14f)
        }
        canvas.drawPath(chevron, arrow)
        val descriptor = BitmapDescriptorFactory.fromBitmap(bmp)
        routeArrowTexture = descriptor
        return descriptor
    }

    private fun clearNaviRoutePolyline() {
        naviRoutePolyline?.remove()
        naviRoutePolyline = null
        // Allow texture rebuild after style changes / process recreation.
        routeArrowTexture = null
    }

    private fun centerPreviewOnUser() {
        if (!hasLocationPermission()) return
        val map = previewMap ?: return
        map.isMyLocationEnabled = true
        map.setOnMyLocationChangeListener { location ->
            map.setOnMyLocationChangeListener(null)
            if (location == null || isDestroyed || navigatingUi) return@setOnMyLocationChangeListener
            val lat = location.latitude
            val lng = location.longitude
            if (lat == 0.0 && lng == 0.0) return@setOnMyLocationChangeListener
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lng), 16f))
        }
        if (cachedCity.isEmpty()) {
            locator.locate { result ->
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    result.onSuccess { cachedCity = it.city }
                    result.onFailure {
                        if (!navigatingUi) setStatus("定位失败：${it.message}")
                    }
                }
            }
        }
    }

    private fun applyGloveMode() {
        val glove = prefs.gloveMode
        val primaryH = if (glove) 64 else 52
        val secondaryH = if (glove) 56 else 48
        val rowH = if (glove) 64 else 56
        binding.btnNavi.minHeight = dp(primaryH)
        binding.btnRoute.minHeight = dp(secondaryH)
        binding.btnStop.minHeight = dp(secondaryH)
        binding.btnSearchStart.minHeight = dp(rowH)
        binding.btnSearchDest.minHeight = dp(rowH)
        binding.etStart.minHeight = dp(rowH)
        binding.etDest.minHeight = dp(rowH)
        binding.btnSettings.minimumWidth = dp(if (glove) 52 else 44)
        binding.btnSettings.minimumHeight = dp(if (glove) 52 else 44)
        val naviTap = dp(if (glove) 52 else 44)
        binding.btnNaviLamp.minimumWidth = naviTap
        binding.btnNaviLamp.minimumHeight = naviTap
        binding.btnNaviExit.minimumWidth = naviTap
        binding.btnNaviExit.minimumHeight = naviTap
        binding.btnNaviOverview.minimumWidth = naviTap
        binding.btnNaviOverview.minimumHeight = naviTap
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun ensurePermissions() {
        // On-demand: use already-granted perms only; request when feature needs them.
        if (hasLocationPermission()) {
            if (previewMap != null) {
                centerPreviewOnUser()
            } else {
                bootstrapCityLocate()
            }
        }
        if (LampBleClient.hasBlePermissions(this)) {
            startLampIfPermitted()
        } else {
            refreshLampPermissionUi()
            requestBlePermissions()
        }
    }

    private fun bootstrapLampAndCity() {
        bootstrapCityLocate()
        startLampIfPermitted()
    }

    private fun bootstrapCityLocate() {
        if (!hasLocationPermission()) return
        locator.locate { result ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { cachedCity = it.city }
            }
        }
    }

    private fun startLampIfPermitted() {
        if (LampBleClient.hasBlePermissions(this)) {
            if (!lampClientActive) {
                lampClient.start()
                lampClientActive = true
            }
        } else {
            showLampState(LampState.NeedPermission)
        }
    }

    private fun stopLampClientIfIdle() {
        if (navigatingUi || !lampClientActive) return
        if (lampPickerVisible) {
            hideLampPicker()
        }
        lampClient.stop()
        lampClientActive = false
    }

    private fun refreshLampPermissionUi() {
        if (!LampBleClient.hasBlePermissions(this)) {
            showLampState(LampState.NeedPermission)
        }
    }

    private fun searchPoi(start: Boolean) {
        val field = if (start) binding.etStart else binding.etDest
        val keyword = field.text.toString().trim()
        if (keyword.isEmpty()) {
            setStatus(if (start) "先输入起点" else "先输入终点")
            return
        }
        hideKeyboard()
        pickingStart = start
        if (cachedCity.isEmpty()) {
            setStatus(getString(R.string.search_nationwide))
        } else {
            setStatus("正在搜索：$keyword")
        }
        val runSearch = { city: String ->
            searcher.search(keyword, city) { result ->
                runOnUiThread {
                    result.fold(
                        onSuccess = { choices ->
                            showResults(choices)
                            if (choices.isEmpty()) {
                                setStatus(if (start) "没有找到起点" else "没有找到终点")
                            } else {
                                val which = if (start) "起点" else "终点"
                                val cityHint =
                                    if (city.isEmpty()) "${getString(R.string.search_nationwide)}；" else ""
                                setStatus("${cityHint}找到 ${choices.size} 条，点选$which")
                            }
                        },
                        onFailure = { setStatus(it.message ?: "搜索失败") }
                    )
                }
            }
        }
        if (cachedCity.isEmpty() && hasLocationPermission()) {
            locator.locate { locateResult ->
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    locateResult.onSuccess { located -> cachedCity = located.city }
                    runSearch(cachedCity)
                }
            }
        } else {
            runSearch(cachedCity)
        }
    }

    private fun onPoiPicked(choice: PoiChoice) {
        if (pickingStart) {
            startPoint = choice.point
            startName = choice.title
            binding.etStart.setText(choice.title)
            setStatus("起点：${choice.title}")
        } else {
            endPoint = choice.point
            endName = choice.title
            binding.etDest.setText(choice.title)
            setStatus("终点：${choice.title}")
        }
    }

    private fun startRide() {
        val end = endPoint
        if (end == null) {
            setStatus("请先搜索并点选终点")
            return
        }
        if (binding.etStart.text.toString().trim().isEmpty()) {
            hideKeyboard()
            hideResults()
            setStatus("正在获取当前位置…")
            locator.locate { result ->
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    result.fold(
                        onSuccess = { start ->
                            cachedCity = start.city
                            navigator.calculate(start.point, end, "当前位置", endName)
                        },
                        onFailure = { setStatus("定位失败：${it.message}") }
                    )
                }
            }
            return
        }
        val start = startPoint
        if (start == null) {
            setStatus("请从搜索结果里点选起点，或清空后用当前位置")
            return
        }
        hideKeyboard()
        hideResults()
        navigator.calculate(start, end, startName, endName)
    }

    private fun showResults(choices: List<PoiChoice>) {
        poiAdapter.replaceAll(choices)
        binding.rvResults.visibility = if (choices.isEmpty()) View.GONE else View.VISIBLE
        if (choices.isNotEmpty()) {
            UiMotion.playEnter(binding.rvResults)
        }
    }

    private fun hideResults() {
        poiAdapter.replaceAll(emptyList())
        binding.rvResults.visibility = View.GONE
    }

    private fun requireLocation(block: () -> Unit) {
        if (!hasLocationPermission()) {
            ActivityCompat.requestPermissions(this, locationPermissions(), REQUEST_LOCATION)
            setStatus("请先允许定位权限，再点一次")
            return
        }
        ensureNotificationPermission()
        block()
    }

    private fun requestBlePermissions() {
        val missing = blePermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQUEST_BLE)
        }
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            REQUEST_NOTIFICATIONS
        )
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun locationPermissions(): Array<String> {
        return arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    }

    private fun blePermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    private fun onBlePermissionSettled() {
        refreshLampPermissionUi()
        if (!LampBleClient.hasBlePermissions(this)) {
            pendingLampPicker = false
            return
        }
        if (pendingLampPicker) {
            pendingLampPicker = false
            openLampPicker()
            return
        }
        startLampIfPermitted()
    }

    private fun showLampState(state: LampState) {
        val text = when (state) {
            LampState.NeedPermission -> getString(R.string.lamp_need_permission)
            LampState.BluetoothOff -> getString(R.string.lamp_bluetooth_off)
            LampState.Scanning -> getString(R.string.lamp_scanning)
            LampState.Connecting -> getString(R.string.lamp_connecting)
            LampState.Connected -> getString(R.string.lamp_connected)
            LampState.Reconnecting -> getString(R.string.lamp_reconnecting)
            LampState.Disconnected -> getString(R.string.lamp_disconnected)
            LampState.ConnectFailed -> getString(R.string.lamp_connect_failed)
        }
        binding.tvLampStatus.text = text
        val dotColor = when (state) {
            LampState.Connected -> R.color.lime
            LampState.Scanning, LampState.Connecting, LampState.Reconnecting -> R.color.text_secondary
            LampState.NeedPermission, LampState.BluetoothOff, LampState.ConnectFailed -> R.color.ios_red
            LampState.Disconnected -> R.color.text_muted
        }
        binding.viewLampDot.background.mutate().setTint(ContextCompat.getColor(this, dotColor))
    }

    private fun openLampPicker() {
        if (!LampBleClient.hasBlePermissions(this)) {
            pendingLampPicker = true
            requestBlePermissions()
            showLampState(LampState.NeedPermission)
            return
        }
        pendingLampPicker = false
        if (lampPickerVisible) {
            return
        }
        lampPickerVisible = true
        binding.panelLampPick.visibility = View.VISIBLE
        if (!lampClientActive) {
            lampClient.start()
            lampClientActive = true
        }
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

    private fun setStatus(text: String) {
        showMessage(text)
    }

    private fun showMessage(text: String) {
        binding.tvStatus.text = text
        binding.tvStatus.visibility = View.VISIBLE
        if (!navigatingUi && binding.panelIdleStatus.visibility != View.VISIBLE) {
            binding.panelIdleStatus.visibility = View.VISIBLE
        }
    }

    private fun showHud(hud: TurnGuidance.Hud) {
        val firstShow = binding.panelTurnFloat.visibility != View.VISIBLE
        binding.panelTurnFloat.visibility = View.VISIBLE
        binding.tvTurn.text = hud.turn
        binding.tvRoads.text = hud.roadsText
        if (hud.arrived) {
            binding.tvDistance.visibility = View.GONE
            binding.tvTurn.textSize = 36f
        } else {
            binding.tvDistance.visibility = View.VISIBLE
            binding.tvDistance.text = hud.stepText
            binding.tvTurn.textSize = 36f
        }
        binding.tvNaviRemainTime.text = hud.remainTimeText
        binding.tvNaviRemainDist.text = hud.remainDistanceText
        binding.tvNaviEta.text = hud.etaText
        val lights = hud.remainLightCount
        if (lights >= 0 && !hud.arrived) {
            binding.ivNaviLights.visibility = View.VISIBLE
            binding.tvNaviLights.visibility = View.VISIBLE
            binding.tvNaviLights.text = lights.toString()
        } else {
            binding.ivNaviLights.visibility = View.GONE
            binding.tvNaviLights.visibility = View.GONE
        }
        if (navigatingUi && !hud.arrived) {
            lastPathRetainMeters = hud.pathMeters
            // Prefer car-location trimming; HUD only seeds the path overlay.
            ensureNaviRoutePolyline(navigator.currentPath(), forceFull = showingOverview)
        }
        if (firstShow) {
            UiMotion.playEnter(binding.panelTurnFloat)
            UiMotion.playEnter(binding.panelNaviPill)
        }
    }

    private fun hideKeyboard() {
        val view = currentFocus ?: binding.etDest
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun EditText.onSearchAction(action: () -> Unit) {
        setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                action()
                true
            } else {
                false
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQUEST_LOCATION -> {
                if (hasLocationPermission()) {
                    centerPreviewOnUser()
                    setStatus("定位已允许，请再点一次导航或搜索")
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                        onBlePermissionSettled()
                    }
                } else {
                    setStatus("需要定位权限才能导航")
                }
            }
            REQUEST_BLE -> {
                onBlePermissionSettled()
            }
            REQUEST_NOTIFICATIONS -> {
                // Navigation can proceed; notification may be limited if denied.
            }
        }
    }

    override fun onStart() {
        super.onStart()
        startLampIfPermitted()
    }

    override fun onResume() {
        super.onResume()
        if (navigatingUi) {
            binding.naviView.onResume()
        } else {
            binding.mapPreview.onResume()
            if (pendingCenterPreview) {
                pendingCenterPreview = false
                centerPreviewOnUser()
            }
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

    override fun onStop() {
        stopLampClientIfIdle()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        binding.mapPreview.onSaveInstanceState(outState)
        binding.naviView.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        clearNaviRoutePolyline()
        lampClient.stop()
        lampClientActive = false
        navigator.destroy()
        locator.release()
        binding.naviView.onDestroy()
        binding.mapPreview.onDestroy()
        previewMap = null
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_LOCATION = 100
        private const val REQUEST_BLE = 101
        private const val REQUEST_NOTIFICATIONS = 102
        private const val NAVI_ROUTE_BLUE = 0xFF1E88E5.toInt()
    }
}