package com.ikari.ridelamp

/**
 * 4-byte lamp packet (big-endian meters):
 * [0] lamp icon: 1左 2右 3直行 4到达 5掉头 6其他
 * [1..2] meters 0..65535
 * [3] flags: bit0=active(1), bit1=arrived
 *
 * AMap iconType → lamp icon via [iconForTurn].
 */
object LampProtocol {
    fun iconForTurn(type: Int): Int {
        return when (type) {
            2, 4, 6 -> 1
            3, 5, 7 -> 2
            9 -> 3
            16 -> 4
            8, 13 -> 5
            else -> 6
        }
    }

    fun packet(iconType: Int, meters: Int, arrived: Boolean): ByteArray {
        val m = meters.coerceIn(0, 65535)
        val flags = (if (arrived) 2 else 0) or 1
        return byteArrayOf(
            iconForTurn(iconType).toByte(),
            (m shr 8).toByte(),
            (m and 0xFF).toByte(),
            flags.toByte()
        )
    }

    fun toHex(bytes: ByteArray): String {
        return bytes.joinToString(" ") { "%02X".format(it) }
    }

    fun guidance(amapIconType: Int, meters: Int): ByteArray {
        return packet(amapIconType, meters, arrived = false)
    }

    fun arrivedPacket(meters: Int = 0): ByteArray {
        return packet(16, meters, arrived = true)
    }
}
