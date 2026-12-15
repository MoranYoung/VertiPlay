package dev.vertiplay.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** Рисует реально отправленные касания: точки, следы, номера указателей (диагностика). */
class TouchVisualizer(ctx: Context) : View(ctx) {
    private val dens = ctx.resources.displayMetrics.density
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xAAFF5252.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt(); strokeWidth = 2f * dens }
    private val trail = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0x66FF8A80 }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 12f * dens; textAlign = Paint.Align.CENTER }

    private val tx = Array(10) { FloatArray(TRAIL) }
    private val ty = Array(10) { FloatArray(TRAIL) }
    private val tn = IntArray(10)
    private var cur = FloatArray(0)

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    /** data = [id, x, y]*N в пикселях экрана. */
    fun setPointers(data: FloatArray) {
        // у кого пропал указатель — очищаем след
        for (id in 0 until 10) {
            var found = false
            var k = 0
            while (k + 2 < data.size) { if (data[k].toInt() == id) found = true; k += 3 }
            if (!found) tn[id] = 0
        }
        var k = 0
        while (k + 2 < data.size) {
            val id = data[k].toInt().coerceIn(0, 9)
            val n = tn[id]
            if (n < TRAIL) {
                tx[id][n] = data[k + 1]; ty[id][n] = data[k + 2]; tn[id] = n + 1
            } else {
                System.arraycopy(tx[id], 1, tx[id], 0, TRAIL - 1)
                System.arraycopy(ty[id], 1, ty[id], 0, TRAIL - 1)
                tx[id][TRAIL - 1] = data[k + 1]; ty[id][TRAIL - 1] = data[k + 2]
            }
            k += 3
        }
        cur = data
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        for (id in 0 until 10) {
            for (j in 0 until tn[id] - 1) c.drawCircle(tx[id][j], ty[id][j], 3f * dens, trail)
        }
        var k = 0
        while (k + 2 < cur.size) {
            val x = cur[k + 1]
            val y = cur[k + 2]
            c.drawCircle(x, y, 22f * dens, dot)
            c.drawCircle(x, y, 22f * dens, ring)
            c.drawText(cur[k].toInt().toString(), x, y + 4f * dens, text)
            k += 3
        }
    }

    companion object {
        private const val TRAIL = 14
    }
}
