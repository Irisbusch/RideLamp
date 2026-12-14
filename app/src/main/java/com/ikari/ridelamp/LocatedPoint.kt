package com.ikari.ridelamp

import com.amap.api.navi.model.NaviLatLng

data class LocatedPoint(
    val point: NaviLatLng,
    val city: String
)