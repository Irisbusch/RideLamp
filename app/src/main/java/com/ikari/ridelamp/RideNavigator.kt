package com.ikari.ridelamp

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.amap.api.navi.AMapNavi
import com.amap.api.navi.AMapNaviListener
import com.amap.api.navi.enums.NaviType
import com.amap.api.navi.model.AMapCalcRouteResult
import com.amap.api.navi.model.AMapLaneInfo
import com.amap.api.navi.model.AMapModelCross
import com.amap.api.navi.model.AMapNaviCameraInfo
import com.amap.api.navi.model.AMapNaviCross
import com.amap.api.navi.model.AMapNaviLocation
import com.amap.api.navi.model.AMapNaviPath
import com.amap.api.navi.model.AMapNaviRouteNotifyData
import com.amap.api.navi.model.AMapNaviTrafficFacilityInfo
import com.amap.api.navi.model.AMapServiceAreaInfo
import com.amap.api.navi.model.AimLessModeCongestionInfo
import com.amap.api.navi.model.AimLessModeStat
import com.amap.api.navi.model.NaviInfo
import com.amap.api.navi.model.NaviLatLng

class RideNavigator(
    context: Context,
    private val lamp: LampBleClient? = null,
    private val onStatus: (String) -> Unit,
    private val onHud: (TurnGuidance.Hud) -> Unit,
    private val onNavigatingChanged: ((Boolean) -> Unit)? = null,
    private val onCarLocation: ((NaviLatLng) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private var destName: String = ""
    private val sendGate = LampSendGate()
    private var useEmulator: Boolean = false
    private var navigating: Boolean = false
    private var yawRecalculating: Boolean = false

    private val listener = object : EmptyNaviListener() {
        override fun onCalculateRouteSuccess(result: AMapCalcRouteResult?) {
            val path: AMapNaviPath? = navi?.naviPath
            val meters = path?.allLength ?: -1
            if (yawRecalculating && navigating) {
                yawRecalculating = false
                onStatus(appContext.getString(R.string.yaw_recalc_success))
                return
            }
            onStatus("算路成功，${TurnGuidance.formatDistance(meters)}")
            val mode = if (useEmulator) NaviType.EMULATOR else NaviType.GPS
            val started = navi?.startNavi(mode) == true
            if (started) {
                setNavigating(true)
                startForegroundSession()
            } else {
                onStatus("启动导航失败")
            }
        }

        override fun onCalculateRouteFailure(result: AMapCalcRouteResult?) {
            yawRecalculating = false
            onStatus("算路失败：${result?.errorCode} ${result?.errorDescription}")
        }

        override fun onNaviInfoUpdate(info: NaviInfo?) {
            if (info == null) return
            onHud(TurnGuidance.Hud.from(info, destName))
            if (info.iconType == 16) {
                emitLamp(16, 0, arrived = true, force = false)
            } else {
                emitLamp(info.iconType, info.curStepRetainDistance, arrived = false, force = false)
            }
        }

        override fun onLocationChange(location: AMapNaviLocation?) {
            if (!navigating || location == null) return
            val coord = location.coord ?: return
            if (coord.latitude == 0.0 && coord.longitude == 0.0) return
            onCarLocation?.invoke(coord)
        }

        override fun onArriveDestination() {
            showArrived()
        }

        override fun onEndEmulatorNavi() {
            showArrived()
        }

        override fun onGpsSignalWeak(weak: Boolean) {
            if (!navigating) return
            if (weak) {
                onStatus(appContext.getString(R.string.gps_signal_weak))
            } else {
                onStatus(appContext.getString(R.string.gps_signal_restored))
            }
        }

        override fun onReCalculateRouteForYaw() {
            if (!navigating) return
            yawRecalculating = true
            onStatus(appContext.getString(R.string.yaw_recalculating))
        }
    }

    private val navi: AMapNavi? = try {
        AMapNavi.getInstance(appContext).also {
            it.setIsNaviTravelView(true)
            it.addAMapNaviListener(listener)
        }
    } catch (e: Exception) {
        onStatus("初始化失败：${e.message}")
        null
    }

    fun calculate(start: NaviLatLng, end: NaviLatLng, fromName: String, toName: String) {
        destName = toName
        useEmulator = false
        yawRecalculating = false
        endSession(stopNaviEngine = true)
        onStatus("从 $fromName 去 $toName，正在算路…")
        if (navi?.calculateRideRoute(start, end) != true) {
            onStatus("算路请求未发出")
        }
    }

    fun startTestRoute() {
        destName = "安定门"
        useEmulator = true
        yawRecalculating = false
        endSession(stopNaviEngine = true)
        onStatus("正在算路…")
        if (navi?.calculateRideRoute(TEST_START, TEST_END) != true) {
            onStatus("算路请求未发出")
        }
    }

    private fun showArrived() {
        onHud(TurnGuidance.Hud.arrived(destName))
        emitLamp(16, 0, arrived = true, force = true)
        endSession(stopNaviEngine = false)
    }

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
        Log.d(TAG, LampProtocol.toHex(bytes))
        client.write(bytes)
    }

    fun currentPath(): AMapNaviPath? = navi?.naviPath

    fun stop() {
        emitLamp(16, 0, arrived = true, force = true)
        endSession(stopNaviEngine = true)
        onStatus("已停止")
    }

    fun destroy() {
        endSession(stopNaviEngine = true)
        navi?.removeAMapNaviListener(listener)
        AMapNavi.destroy()
    }

    private fun startForegroundSession() {
        try {
            NaviForegroundService.start(appContext)
        } catch (e: Exception) {
            onStatus(appContext.getString(R.string.navi_fgs_failed))
            Log.w(TAG, "FGS start failed", e)
        }
    }

    private fun endSession(stopNaviEngine: Boolean) {
        yawRecalculating = false
        if (stopNaviEngine) {
            navi?.stopNavi()
        }
        setNavigating(false)
        try {
            NaviForegroundService.stop(appContext)
        } catch (e: Exception) {
            Log.w(TAG, "FGS stop failed", e)
        }
    }

    private fun setNavigating(active: Boolean) {
        if (navigating == active) return
        navigating = active
        onNavigatingChanged?.invoke(active)
    }

    companion object {
        private const val TAG = "RideLamp"
        val TEST_START = NaviLatLng(39.936620, 116.403150)
        val TEST_END = NaviLatLng(39.948780, 116.410980)
    }
}

private abstract class EmptyNaviListener : AMapNaviListener {
    override fun onInitNaviFailure() {}
    override fun onInitNaviSuccess() {}
    override fun onStartNavi(type: Int) {}
    override fun onTrafficStatusUpdate() {}
    override fun onLocationChange(location: AMapNaviLocation?) {}
    override fun onGetNavigationText(type: Int, text: String?) {}
    override fun onGetNavigationText(text: String?) {}
    override fun onEndEmulatorNavi() {}
    override fun onArriveDestination() {}
    override fun onCalculateRouteFailure(errorInfo: Int) {}
    override fun onReCalculateRouteForYaw() {}
    override fun onReCalculateRouteForTrafficJam() {}
    override fun onArrivedWayPoint(wayID: Int) {}
    override fun onGpsOpenStatus(enabled: Boolean) {}
    override fun onNaviInfoUpdate(info: NaviInfo?) {}
    override fun updateCameraInfo(info: Array<out AMapNaviCameraInfo>?) {}
    override fun updateIntervalCameraInfo(
        start: AMapNaviCameraInfo?,
        end: AMapNaviCameraInfo?,
        status: Int
    ) {}
    override fun onServiceAreaUpdate(info: Array<out AMapServiceAreaInfo>?) {}
    override fun showCross(cross: AMapNaviCross?) {}
    override fun hideCross() {}
    override fun showModeCross(cross: AMapModelCross?) {}
    override fun hideModeCross() {}
    override fun showLaneInfo(
        laneInfos: Array<out AMapLaneInfo>?,
        laneBackgroundInfo: ByteArray?,
        laneRecommendedInfo: ByteArray?
    ) {}
    override fun showLaneInfo(info: AMapLaneInfo?) {}
    override fun hideLaneInfo() {}
    override fun onCalculateRouteSuccess(routeIds: IntArray?) {}
    override fun onCalculateRouteSuccess(result: AMapCalcRouteResult?) {}
    override fun onCalculateRouteFailure(result: AMapCalcRouteResult?) {}
    override fun notifyParallelRoad(parallelRoadType: Int) {}
    override fun OnUpdateTrafficFacility(infos: Array<out AMapNaviTrafficFacilityInfo>?) {}
    override fun OnUpdateTrafficFacility(info: AMapNaviTrafficFacilityInfo?) {}
    override fun updateAimlessModeStatistics(stat: AimLessModeStat?) {}
    override fun updateAimlessModeCongestionInfo(info: AimLessModeCongestionInfo?) {}
    override fun onPlayRing(type: Int) {}
    override fun onNaviRouteNotify(data: AMapNaviRouteNotifyData?) {}
    override fun onGpsSignalWeak(weak: Boolean) {}
}
