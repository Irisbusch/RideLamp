package com.ikari.ridelamp

import java.nio.charset.StandardCharsets
import java.util.regex.Pattern

/**
 * BikeFront ASCII lamp protocol, matching 骑行灯控 1.0.0.
 *
 * Control writes the command name as US-ASCII (`ON`, `LEFT`, …).
 * Status notifications/reads are 11-byte strings: `C0 L0 R0 M0`.
 */
object LampProtocol {
    private val STATUS_PATTERN: Pattern = Pattern.compile("C([01]) L([01]) R([01]) M([012])")

    enum class Command(val label: String) {
        ON("一键开灯"),
        OFF("全部关灯"),
        LEFT("左转"),
        RIGHT("右转"),
        HAZARD("双闪"),
        STOP("取消转向"),
        LIGHT1("主灯开启"),
        LIGHT0("主灯关闭"),
        RED1("尾灯常亮"),
        RED2("尾灯闪烁"),
        RED0("尾灯关闭");

        fun bytes(): ByteArray = name.toByteArray(StandardCharsets.US_ASCII)
    }

    data class Status(
        val head: Boolean,
        val left: Boolean,
        val right: Boolean,
        val red: Int,
    ) {
        fun turnLabel(): String {
            return when {
                left && right -> "双闪"
                left -> "左转"
                right -> "右转"
                else -> "未转向"
            }
        }

        fun redLabel(): String {
            return when (red) {
                1 -> "常亮"
                2 -> "闪烁"
                else -> "关闭"
            }
        }
    }

    fun parse(bytes: ByteArray?): Status? {
        if (bytes == null || bytes.size != 11) return null
        val matcher = STATUS_PATTERN.matcher(String(bytes, StandardCharsets.US_ASCII))
        if (!matcher.matches()) return null
        return Status(
            head = matcher.group(1) == "1",
            left = matcher.group(2) == "1",
            right = matcher.group(3) == "1",
            red = matcher.group(4)!!.toInt(),
        )
    }

    fun toHex(bytes: ByteArray): String {
        return bytes.joinToString(" ") { "%02X".format(it) }
    }
}
