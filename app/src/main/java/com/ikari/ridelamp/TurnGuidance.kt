package com.ikari.ridelamp

import com.amap.api.navi.model.NaviInfo
import java.util.Calendar
import java.util.Locale

object TurnGuidance {
    data class Hud(
        val turn: String,
        val stepMeters: Int,
        val pathMeters: Int,
        val pathRetainSeconds: Int,
        val remainLightCount: Int,
        val currentRoad: String,
        val nextRoad: String,
        val arrived: Boolean = false
    ) {
        val stepText: String get() = if (arrived) "" else formatDistance(stepMeters)
        val pathText: String get() = if (arrived) "导航结束" else "全程剩余 ${formatDistance(pathMeters)}"
        val remainDistanceText: String get() = formatDistanceCompact(pathMeters)
        val remainTimeText: String get() = formatDuration(pathRetainSeconds)
        val etaText: String get() = formatEta(pathRetainSeconds)
        val roadsText: String
            get() {
                if (arrived) return nextRoad.ifBlank { "目的地" }
                val current = currentRoad.ifBlank { "当前道路" }
                return if (nextRoad.isBlank()) current else "$current  →  $nextRoad"
            }

        companion object {
            fun from(info: NaviInfo, destName: String = ""): Hud {
                if (isArriveIcon(info.iconType)) {
                    return arrived(destName.ifBlank { info.nextRoadName.orEmpty() })
                }
                return Hud(
                    turn = label(info.iconType),
                    stepMeters = info.curStepRetainDistance,
                    pathMeters = info.pathRetainDistance,
                    pathRetainSeconds = info.pathRetainTime,
                    remainLightCount = info.routeRemainLightCount,
                    currentRoad = info.currentRoadName.orEmpty(),
                    nextRoad = info.nextRoadName.orEmpty()
                )
            }

            fun arrived(destName: String): Hud {
                return Hud(
                    turn = "已到达",
                    stepMeters = 0,
                    pathMeters = 0,
                    pathRetainSeconds = 0,
                    remainLightCount = 0,
                    currentRoad = "",
                    nextRoad = destName,
                    arrived = true
                )
            }
        }
    }

    fun formatDistance(meters: Int): String {
        if (meters < 0) return "--"
        return if (meters >= 1000) {
            "${"%.1f".format(Locale.CHINA, meters / 1000.0)} 公里"
        } else {
            "$meters 米"
        }
    }

    fun formatDistanceCompact(meters: Int): String {
        if (meters < 0) return "--"
        return if (meters >= 1000) {
            "${"%.1f".format(Locale.CHINA, meters / 1000.0)}公里"
        } else {
            "${meters}米"
        }
    }

    fun formatDuration(seconds: Int): String {
        if (seconds < 0) return "--"
        val minutes = (seconds + 59) / 60
        return if (minutes >= 60) {
            val h = minutes / 60
            val m = minutes % 60
            if (m == 0) "${h}小时" else "${h}小时${m}分钟"
        } else {
            "${minutes.coerceAtLeast(1)}分钟"
        }
    }

    fun formatEta(seconds: Int): String {
        if (seconds < 0) return "--"
        val cal = Calendar.getInstance()
        cal.add(Calendar.SECOND, seconds.coerceAtLeast(0))
        return String.format(
            Locale.CHINA,
            "%02d:%02d到达",
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE)
        )
    }

    fun label(type: Int): String {
        return when (type) {
            2 -> "左转"
            3 -> "右转"
            4 -> "左前方"
            5 -> "右前方"
            6 -> "左后方"
            7 -> "右后方"
            8 -> "掉头"
            9 -> "直行"
            10 -> "途经点"
            11 -> "进环岛"
            12 -> "出环岛"
            13 -> "右转掉头"
            14 -> "服务区"
            15 -> "收费站"
            16 -> "到达"
            else -> "转向"
        }
    }

    fun isArriveIcon(type: Int): Boolean {
        return type == 16
    }
}
