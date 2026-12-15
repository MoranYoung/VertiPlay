package dev.vertiplay.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** График задержки программной цепочки (p50/p95/p99, мс) за последние секунды. */
class LatencyGraphView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val n = 90
    private val p50 = FloatArray(n)
    private val p95 = FloatArray(n)
    private val p99 = FloatArray(n)
    private var count = 0
    private val dens = ctx.resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * dens }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF; strokeWidth = 1f; textSize = 10f * dens }

    fun push(a: Long, b: Long, c: Long) {
        if (count == n) {
            System.arraycopy(p50, 1, p50, 0, n - 1)
            System.arraycopy(p95, 1, p95, 0, n - 1)
            System.arraycopy(p99, 1, p99, 0, n - 1)
            count--
        }
        p50[count] = a / 1000f; p95[count] = b / 1000f; p99[count] = c / 1000f
        count++
        invalidate()
    }

    fun clear() { count = 0; invalidate() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        var max = 4f // цель p95 < 3 мс — шкала не меньше 4 мс
        for (i in 0 until count) if (p99[i] > max) max = p99[i]
        // линия цели 3 мс
        val ty = h - h * 3f / max
        grid.color = 0x88FFB74D.toInt()
        c.drawLine(0f, ty, w, ty, grid)
        c.drawText("3 ms", 4f, ty - 4f, grid)
        grid.color = 0x55FFFFFF
        c.drawLine(0f, h - 1, w, h - 1, grid)
        c.drawText("%.1f ms".format(max), 4f, 12f * dens, grid)
        draw(c, p99, 0xFFEF5350.toInt(), w, h, max)
        draw(c, p95, 0xFFFFCA28.toInt(), w, h, max)
        draw(c, p50, 0xFF66BB6A.toInt(), w, h, max)
    }

    private fun draw(c: Canvas, a: FloatArray, color: Int, w: Float, h: Float, max: Float) {
        if (count < 2) return
        line.color = color
        val dx = w / (n - 1)
        for (i in 1 until count) {
            c.drawLine((i - 1) * dx, h - h * a[i - 1] / max, i * dx, h - h * a[i] / max, line)
        }
    }
}
