package dev.vertiplay.shizuku

import dev.vertiplay.mapper.Codes
import kotlin.math.abs

/**
 * Приведение осей любого геймпада к единой раскладке приложения:
 * X/Y — левый стик, RX/RY — правый стик, Z — LT, RZ — RT.
 *
 * Производители используют разные оси:
 *  - Xbox (USB, xpad), DualSense: правый стик RX/RY, триггеры Z/RZ;
 *  - большинство Android/HID-геймпадов (GameSir, 8BitDo, Xbox по Bluetooth): правый стик Z/RZ,
 *    триггеры BRAKE/GAS;
 *  - DualShock через hid-generic: правый стик Z/RZ, триггеры RX/RY.
 *
 * Признак стика — в покое он стоит посередине диапазона, триггер — у минимума.
 */
object AxisLayout {
    class Range(val min: Int, val max: Int, val value: Int) {
        val centered: Boolean get() = abs(value - (min + max) / 2f) < (max - min) * 0.25f
    }

    /** @return код оси устройства -> код в единой раскладке (−1 — ось не используется). */
    fun remap(axes: Map<Int, Range>): IntArray {
        val map = IntArray(Codes.MAX_ABS) { it }
        val z = axes[Codes.ABS_Z]
        val rz = axes[Codes.ABS_RZ]
        val rx = axes[Codes.ABS_RX]
        val ry = axes[Codes.ABS_RY]
        val hasZ = z != null && rz != null
        val hasR = rx != null && ry != null
        val pedals = Codes.ABS_GAS in axes || Codes.ABS_BRAKE in axes

        fun rightStickOnZ() {
            map[Codes.ABS_Z] = Codes.ABS_RX
            map[Codes.ABS_RZ] = Codes.ABS_RY
        }

        fun pedalsAsTriggers() {
            map[Codes.ABS_BRAKE] = Codes.ABS_Z
            map[Codes.ABS_GAS] = Codes.ABS_RZ
        }

        when {
            hasZ && pedals -> {
                rightStickOnZ()
                pedalsAsTriggers()
                if (hasR) { map[Codes.ABS_RX] = -1; map[Codes.ABS_RY] = -1 }
            }
            hasZ && hasR -> {
                if (z!!.centered && rz!!.centered && !rx!!.centered && !ry!!.centered) {
                    rightStickOnZ()
                    map[Codes.ABS_RX] = Codes.ABS_Z
                    map[Codes.ABS_RY] = Codes.ABS_RZ
                }
            }
            hasZ -> if (z!!.centered && rz!!.centered) rightStickOnZ()
            pedals -> pedalsAsTriggers()
        }
        return map
    }

    /** true — ось (в единой раскладке) триггер 0..1, false — стик/хат −1..1. */
    fun isUnit(code: Int, min: Int): Boolean = when (code) {
        Codes.ABS_X, Codes.ABS_Y, Codes.ABS_RX, Codes.ABS_RY, Codes.ABS_HAT0X, Codes.ABS_HAT0Y -> false
        Codes.ABS_Z, Codes.ABS_RZ, Codes.ABS_GAS, Codes.ABS_BRAKE -> true
        else -> min >= 0
    }
}
