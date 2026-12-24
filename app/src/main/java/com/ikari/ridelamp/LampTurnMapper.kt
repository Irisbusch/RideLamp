package com.ikari.ridelamp

/**
 * Maps AMap navi iconType onto BikeFront turn commands.
 * Firmware auto-cancels LEFT/RIGHT/HAZARD after about 30 seconds.
 */
object LampTurnMapper {
    fun commandFor(amapIconType: Int, arrived: Boolean): LampProtocol.Command {
        if (arrived || amapIconType == 16) return LampProtocol.Command.STOP
        return when (amapIconType) {
            2, 4, 6, 8 -> LampProtocol.Command.LEFT
            3, 5, 7, 13 -> LampProtocol.Command.RIGHT
            else -> LampProtocol.Command.STOP
        }
    }
}
