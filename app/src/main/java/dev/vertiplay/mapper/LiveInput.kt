package dev.vertiplay.mapper

/** Текущее состояние геймпада по сырым событиям монитора (для визуализации в редакторе). */
class LiveInput {
    private val keys = HashSet<Int>()
    private val axes = FloatArray(Codes.MAX_ABS)

    fun feed(data: IntArray) {
        var i = 0
        while (i + 3 < data.size) {
            val type = data[i]
            val code = data[i + 1]
            val value = data[i + 2]
            val norm = data[i + 3]
            i += 4
            if (type == 1) {
                if (value != 0) keys.add(code) else keys.remove(code)
            } else if (type == 3 && code in 0 until Codes.MAX_ABS) {
                axes[code] = if (code == Codes.ABS_HAT0X || code == Codes.ABS_HAT0Y) value.toFloat() else norm / 1000f
            }
        }
    }

    /** Значение оси для источника «ось+». */
    fun axis(src: Int): Float {
        val c = BindingFactory.axisOf(src)
        return if (c >= 0) axes[c] else 0f
    }

    fun isDown(src: Int): Boolean = when {
        src <= 0 -> false
        src < Codes.MAX_KEY -> src in keys
        src in Codes.AXIS_POS until Codes.AXIS_POS + Codes.MAX_ABS -> axes[src - Codes.AXIS_POS] > 0.5f
        src in Codes.AXIS_NEG until Codes.AXIS_NEG + Codes.MAX_ABS -> axes[src - Codes.AXIS_NEG] < -0.5f
        src == Codes.HAT_UP -> axes[Codes.ABS_HAT0Y] < -0.5f
        src == Codes.HAT_DOWN -> axes[Codes.ABS_HAT0Y] > 0.5f
        src == Codes.HAT_LEFT -> axes[Codes.ABS_HAT0X] < -0.5f
        src == Codes.HAT_RIGHT -> axes[Codes.ABS_HAT0X] > 0.5f
        else -> false
    }
}
