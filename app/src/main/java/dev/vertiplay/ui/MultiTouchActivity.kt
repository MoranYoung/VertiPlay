package dev.vertiplay.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import dev.vertiplay.R
import dev.vertiplay.databinding.ActivityMultitouchBinding

/** Полигон мультитача: мишени и счётчик «сколько касаний одновременно видит система». */
class MultiTouchActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val b = ActivityMultitouchBinding.inflate(layoutInflater)
        setContentView(b.root)
        Ui.toast(this, R.string.mt_hint)
    }
}

class MultiTouchView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val dens = ctx.resources.displayMetrics.density
    private val target = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF4FC3F7.toInt(); strokeWidth = 3f * dens }
    private val hit = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0x884FC3F7.toInt() }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xCCFF5252.toInt() }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 18f * dens }
    private val xs = FloatArray(20)
    private val ys = FloatArray(20)
    private var n = 0
    private var max = 0
    private val cols = 3
    private val rowsN = 5
    private val touched = BooleanArray(cols * rowsN)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val act = e.actionMasked
        // касание верхней строки сбрасывает максимум
        if (act == MotionEvent.ACTION_DOWN && e.y < topArea()) max = 0
        n = when (act) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 0
            MotionEvent.ACTION_POINTER_UP -> e.pointerCount - 1
            else -> e.pointerCount
        }
        if (n > max) max = n
        val cnt = minOf(e.pointerCount, 20)
        for (i in 0 until cnt) { xs[i] = e.getX(i); ys[i] = e.getY(i) }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) for (i in touched.indices) touched[i] = false
        for (i in 0 until cnt) {
            if (act == MotionEvent.ACTION_POINTER_UP && i == e.actionIndex) continue
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) continue
            val c = (xs[i] / (width / cols)).toInt().coerceIn(0, cols - 1)
            val r = ((ys[i] - topArea()) / ((height - topArea()) / rowsN)).toInt()
            if (r in 0 until rowsN) touched[r * cols + c] = true
        }
        invalidate()
        return true
    }

    private fun topArea() = 90f * dens

    override fun onDraw(c: Canvas) {
        c.drawColor(0xFF0F1419.toInt())
        val cw = width / cols.toFloat()
        val ch = (height - topArea()) / rowsN
        for (r in 0 until rowsN) for (cc in 0 until cols) {
            val cx = cw * cc + cw / 2
            val cy = topArea() + ch * r + ch / 2
            val rad = minOf(cw, ch) * 0.32f
            if (touched[r * cols + cc]) c.drawCircle(cx, cy, rad, hit)
            c.drawCircle(cx, cy, rad, target)
        }
        for (i in 0 until n.coerceAtMost(20)) c.drawCircle(xs[i], ys[i], 26f * dens, dot)
        c.drawText(context.getString(R.string.mt_now, n, max), 16f * dens, 40f * dens, txt)
        c.drawText(context.getString(R.string.mt_tap_reset), 16f * dens, 66f * dens, txt)
    }

    override fun performClick(): Boolean = super.performClick()
}
