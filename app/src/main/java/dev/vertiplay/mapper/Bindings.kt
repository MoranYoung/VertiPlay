package dev.vertiplay.mapper

import dev.vertiplay.data.Binding
import dev.vertiplay.data.Layout

/**
 * Раскладка в виде «структуры массивов» (SoA) — для горячего пути без аллокаций.
 * Строится один раз при смене пресета.
 */
class LayoutData(val n: Int) {
    val type = IntArray(n)
    val src = IntArray(n)
    val src2 = IntArray(n)
    val src3 = IntArray(n)
    val src4 = IntArray(n)
    val x = FloatArray(n)
    val y = FloatArray(n)
    val x2 = FloatArray(n)
    val y2 = FloatArray(n)
    val r = FloatArray(n)
    val hz = FloatArray(n)
    val dur = IntArray(n)
    val dead = FloatArray(n)
    val curve = IntArray(n)
    val sensX = FloatArray(n)
    val sensY = FloatArray(n)
    val accel = FloatArray(n)
    val invX = BooleanArray(n)
    val invY = BooleanArray(n)
    val hold = BooleanArray(n)
    val thr = FloatArray(n)
    val layer = IntArray(n)
    val layerTarget = IntArray(n)
    val special = IntArray(n)
    val dpadMode = IntArray(n)
    val loop = BooleanArray(n)
    val dpad = FloatArray(n * 8)
    val macro = arrayOfNulls<FloatArray>(n)

    companion object {
        const val MAX = 64
        val EMPTY = LayoutData(0)

        /** Шаги макроса: по 6 float — [op, x1, y1, x2, y2, ms]; op: 0 — касание/удержание, 1 — пауза, 2 — свайп. */
        fun parseMacro(s: String): FloatArray? {
            if (s.isBlank()) return null
            val out = ArrayList<Float>()
            for (part in s.split(';')) {
                val t = part.trim().split(Regex("\\s+"))
                if (t.isEmpty() || t[0].isEmpty()) continue
                try {
                    when (t[0].uppercase()) {
                        "T" -> out.addAll(listOf(0f, t[1].toFloat(), t[2].toFloat(), 0f, 0f, t[3].toFloat().coerceAtLeast(1f)))
                        "W" -> out.addAll(listOf(1f, 0f, 0f, 0f, 0f, t[1].toFloat().coerceAtLeast(1f)))
                        "S" -> out.addAll(listOf(2f, t[1].toFloat(), t[2].toFloat(), t[3].toFloat(), t[4].toFloat(), t[5].toFloat().coerceAtLeast(1f)))
                    }
                } catch (_: Exception) {
                    // некорректный шаг пропускаем
                }
            }
            return if (out.isEmpty()) null else out.toFloatArray()
        }

        fun build(l: Layout, camMul: Float): LayoutData {
            val list: List<Binding> = if (l.items.size > MAX) l.items.subList(0, MAX) else l.items
            val d = LayoutData(list.size)
            for ((i, b) in list.withIndex()) {
                d.type[i] = b.type.id
                d.src[i] = b.src; d.src2[i] = b.src2; d.src3[i] = b.src3; d.src4[i] = b.src4
                d.x[i] = b.x; d.y[i] = b.y; d.x2[i] = b.x2; d.y2[i] = b.y2; d.r[i] = b.r
                d.hz[i] = b.hz.coerceIn(1f, 30f); d.dur[i] = b.durMs.coerceAtLeast(1)
                d.dead[i] = b.dead.coerceIn(0f, 0.95f); d.curve[i] = b.curve
                val cm = if (b.type.id == 5) camMul else 1f
                d.sensX[i] = b.sensX * cm; d.sensY[i] = b.sensY * cm; d.accel[i] = b.accel
                d.invX[i] = b.invX; d.invY[i] = b.invY; d.hold[i] = b.hold
                d.thr[i] = b.threshold.coerceIn(0.05f, 0.95f)
                d.layer[i] = b.layer; d.layerTarget[i] = b.layerTarget
                d.special[i] = b.special; d.loop[i] = b.loop; d.dpadMode[i] = b.dpadMode
                for (k in 0 until 8) d.dpad[i * 8 + k] = b.dpad[k]
                if (b.type.id == 9) d.macro[i] = parseMacro(b.macro)
            }
            return d
        }
    }
}
