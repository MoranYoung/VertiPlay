package dev.vertiplay.mapper

/**
 * Единое пространство «источников» ввода геймпада:
 *  1..767     — коды кнопок evdev (EV_KEY);
 *  1000..1063 — ось в положительную сторону (для триггеров 0..max — «нажат»);
 *  1100..1163 — ось в отрицательную сторону;
 *  2000..2003 — виртуальные направления хата (вверх/вниз/влево/вправо).
 */
object Codes {
    const val BTN_SOUTH = 304
    const val BTN_EAST = 305
    const val BTN_C = 306
    const val BTN_NORTH = 307
    const val BTN_WEST = 308
    const val BTN_Z = 309
    const val BTN_TL = 310
    const val BTN_TR = 311
    const val BTN_TL2 = 312
    const val BTN_TR2 = 313
    const val BTN_SELECT = 314
    const val BTN_START = 315
    const val BTN_MODE = 316
    const val BTN_THUMBL = 317
    const val BTN_THUMBR = 318
    const val BTN_DPAD_UP = 544
    const val BTN_DPAD_DOWN = 545
    const val BTN_DPAD_LEFT = 546
    const val BTN_DPAD_RIGHT = 547

    const val ABS_X = 0
    const val ABS_Y = 1
    const val ABS_Z = 2
    const val ABS_RX = 3
    const val ABS_RY = 4
    const val ABS_RZ = 5
    const val ABS_GAS = 9
    const val ABS_BRAKE = 10
    const val ABS_HAT0X = 16
    const val ABS_HAT0Y = 17

    const val AXIS_POS = 1000
    const val AXIS_NEG = 1100
    const val HAT_UP = 2000
    const val HAT_DOWN = 2001
    const val HAT_LEFT = 2002
    const val HAT_RIGHT = 2003

    const val MAX_KEY = 768
    const val MAX_ABS = 64

    fun axisName(c: Int): String = when (c) {
        ABS_X -> "LX"; ABS_Y -> "LY"; ABS_Z -> "Z"; ABS_RX -> "RX"; ABS_RY -> "RY"; ABS_RZ -> "RZ"
        ABS_GAS -> "GAS"; ABS_BRAKE -> "BRAKE"; ABS_HAT0X -> "HAT-X"; ABS_HAT0Y -> "HAT-Y"
        else -> "ABS_$c"
    }

    fun keyName(c: Int): String = when (c) {
        BTN_SOUTH -> "A (SOUTH)"; BTN_EAST -> "B (EAST)"; BTN_C -> "C"
        BTN_NORTH -> "X (NORTH)"; BTN_WEST -> "Y (WEST)"; BTN_Z -> "Z"
        BTN_TL -> "LB"; BTN_TR -> "RB"; BTN_TL2 -> "LT (кнопка)"; BTN_TR2 -> "RT (кнопка)"
        BTN_SELECT -> "Select"; BTN_START -> "Start"; BTN_MODE -> "Mode"
        BTN_THUMBL -> "L3"; BTN_THUMBR -> "R3"
        BTN_DPAD_UP -> "D↑"; BTN_DPAD_DOWN -> "D↓"; BTN_DPAD_LEFT -> "D←"; BTN_DPAD_RIGHT -> "D→"
        else -> "KEY_$c"
    }

    /** Читаемое имя источника для интерфейса. */
    fun label(src: Int): String = when {
        src == 0 -> "—"
        src in 1..(MAX_KEY - 1) -> keyName(src)
        src in AXIS_POS until AXIS_POS + MAX_ABS -> axisName(src - AXIS_POS) + "+"
        src in AXIS_NEG until AXIS_NEG + MAX_ABS -> axisName(src - AXIS_NEG) + "−"
        src == HAT_UP -> "Hat ↑"
        src == HAT_DOWN -> "Hat ↓"
        src == HAT_LEFT -> "Hat ←"
        src == HAT_RIGHT -> "Hat →"
        else -> "#$src"
    }
}
