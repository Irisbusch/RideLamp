package com.ikari.ridelamp

import android.content.Context
import com.amap.api.location.AMapLocationClient
import com.amap.api.location.AMapLocationClientOption
import com.amap.api.navi.model.NaviLatLng

class OnceLocator(context: Context) {
    private val appContext = context.applicationContext
    private var client: AMapLocationClient? = null

    fun locate(onResult: (Result<LocatedPoint>) -> Unit) {
        try {
            release()
            val next = AMapLocationClient(appContext)
            client = next
            next.setLocationOption(
                AMapLocationClientOption().apply {
                    locationMode = AMapLocationClientOption.AMapLocationMode.Hight_Accuracy
                    isOnceLocation = true
                    isOnceLocationLatest = true
                    httpTimeOut = TIMEOUT_MS
                    isNeedAddress = true
                }
            )
            next.setLocationListener { location ->
                val result = when {
                    location == null || location.errorCode != 0 ->
                        Result.failure(IllegalStateException(location?.errorInfo ?: "无结果"))
                    location.latitude == 0.0 && location.longitude == 0.0 ->
                        Result.failure(IllegalStateException("坐标无效"))
                    else -> {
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
                    }
                }
                onResult(result)
            }
            next.startLocation()
        } catch (e: Exception) {
            onResult(Result.failure(e))
        }
    }

    fun release() {
        client?.stopLocation()
        client?.onDestroy()
        client = null
    }

    companion object {
        private const val TIMEOUT_MS = 8000L
    }
}
