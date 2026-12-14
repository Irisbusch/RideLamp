package com.ikari.ridelamp

import com.amap.api.navi.model.NaviLatLng
import com.amap.api.services.core.PoiItem

data class PoiChoice(
    val title: String,
    val address: String,
    val lat: Double,
    val lng: Double
) {
    val point: NaviLatLng get() = NaviLatLng(lat, lng)

    companion object {
        fun from(item: PoiItem): PoiChoice? {
            val point = item.latLonPoint ?: return null
            val address = listOfNotNull(item.cityName, item.adName, item.snippet)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(" ")
                .ifEmpty { "无地址" }
            val title = item.title.orEmpty().ifEmpty { "未命名地点" }
            return PoiChoice(title, address, point.latitude, point.longitude)
        }
    }
}
