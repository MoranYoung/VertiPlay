package dev.vertiplay.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import dev.vertiplay.data.BindType
import dev.vertiplay.data.Binding
import dev.vertiplay.data.Layout
import dev.vertiplay.data.Vis
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Один View для рисования всех экранных кнопок (раздел 6.5).
 * Окно НЕ перехватывает касания (FLAG_NOT_TOUCHABLE), анимаций нет:
 * перерисовка только при изменении данных/маски нажатий.
 */
class ButtonsOverlayView(ctx: Context) : View(ctx) {
    var layout: Layout? = null
        set(v) { field = v; invalidate() }
    var visMode = Vis.OUTLINE
    var alphaPct = 60
    var strokeDp = 2
    var labelSp = 12
    var strokeColor = 0xFF4FC3F7.toInt()
    var fillColor = 0xFF4FC3F7.toInt()
    var allHidden = false
    var editMode = false
    var gridOn = false
    var selectedId = -1

    private var mask = 0L
    private var dirs = FloatArray(0)
    private var zonesUntil = 0L
    private val dens = ctx.resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()
    private val layerColors = intArrayOf(0, 0xFFFFB74D.toInt(), 0xFF81C784.toInt(), 0xFFBA68C8.toInt())

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    /** Новая маска нажатых привязок; перерисовка только при изменении. */
    fun setMask(m: Long) {
        if (m == mask) return
        mask = m
        invalidate()
    }

    /** Тройки [номер привязки, x, y]: для стика — отклонение −1..1, для крестовины x — биты ↑1 ↓2 ←4 →8. */
    fun setDirections(data: FloatArray) {
        if (data.contentEquals(dirs)) return
        dirs = data
        invalidate()
    }

    private fun dirX(i: Int): Float {
        var o = 0
        while (o + 2 < dirs.size) { if (dirs[o].toInt() == i) return dirs[o + 1]; o += 3 }
        return 0f
    }

    private fun dirY(i: Int): Float {
        var o = 0
        while (o + 2 < dirs.size) { if (dirs[o].toInt() == i) return dirs[o + 2]; o += 3 }
        return 0f
    }

    /** Показать все зоны на заданное время. */
    fun showZones(ms: Long) {
        zonesUntil = SystemClock.uptimeMillis() + ms
        invalidate()
        postDelayed({ invalidate() }, ms + 30)
    }

    fun refresh() = invalidate()

    override fun onDraw(c: Canvas) {
        val l = layout ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        val s = min(w, h)
        val forced = SystemClock.uptimeMillis() < zonesUntil
        if (gridOn && editMode) drawGrid(c, w, h)
        if (allHidden && !forced && !editMode) return
        val a = (alphaPct.coerceIn(0, 100) * 255 / 100)
        stroke.strokeWidth = strokeDp * dens
        text.textSize = labelSp * dens
        for ((i, b) in l.items.withIndex()) {
            if (i >= 64) break
            var mode = if (b.vis != Vis.INHERIT) b.vis else visMode
            val pressed = ((mask shr i) and 1L) == 1L
            if (editMode || forced) {
                if (mode == Vis.HIDDEN || mode == Vis.FLASH || mode == Vis.EDIT_ONLY) mode = Vis.OUTLINE
            }
            when (mode) {
                Vis.HIDDEN -> continue
                Vis.FLASH -> if (!pressed) continue
                Vis.EDIT_ONLY -> if (!editMode) continue
            }
            val filled = mode == Vis.FILLED || pressed
            val base = if (b.layer in 1..3) layerColors[b.layer] else strokeColor
            val fc = if (b.layer in 1..3) layerColors[b.layer] else fillColor
            stroke.color = withAlpha(base, if (b.id == selectedId && editMode) 255 else a)
            fill.color = withAlpha(fc, if (pressed) a else a * 40 / 100)
            stroke.pathEffect = null
            drawBinding(c, i, b, w, h, s, filled, mode, a)
        }
    }

    /** Положение «шляпки» стика внутри зоны: повторяет направление геймпада в реальном времени. */
    private fun drawKnob(c: Canvas, i: Int, x: Float, y: Float, r: Float, a: Int) {
        var dx = dirX(i)
        var dy = dirY(i)
        if (dx == 0f && dy == 0f) return
        val mag = hypot(dx, dy)
        if (mag > 1f) { dx /= mag; dy /= mag }
        val kx = x + dx * r
        val ky = y + dy * r
        c.drawLine(x, y, kx, ky, stroke)
        fill.color = withAlpha(stroke.color, a)
        c.drawCircle(kx, ky, (r * 0.28f).coerceAtLeast(7f * dens), fill)
    }

    private fun drawBinding(c: Canvas, index: Int, b: Binding, w: Float, h: Float, s: Float, filled: Boolean, mode: Int, a: Int) {
        val x = b.x * w
        val y = b.y * h
        val r = b.r * s
        when (b.type) {
            BindType.DPAD -> {
                val names = arrayOf("↑", "↓", "←", "→")
                val rr = 0.04f * s
                val bits = dirX(index).toInt()
                val color = fill.color
                for (d in 0..3) {
                    val px = b.dpad[d * 2] * w
                    val py = b.dpad[d * 2 + 1] * h
                    // подсвечивается только нажатое направление, а не вся крестовина
                    val on = (bits shr d) and 1 == 1
                    fill.color = if (on) withAlpha(color, a) else withAlpha(color, a * 40 / 100)
                    if (on || mode == Vis.FILLED) c.drawCircle(px, py, rr, fill)
                    c.drawCircle(px, py, rr, stroke)
                    drawLabel(c, names[d], px, py)
                }
            }
            BindType.SWIPE -> {
                val x2 = b.x2 * w
                val y2 = b.y2 * h
                c.drawCircle(x, y, r * 0.5f, stroke)
                c.drawLine(x, y, x2, y2, stroke)
                val ang = atan2(y2 - y, x2 - x)
                val al = 14f * dens
                path.reset()
                path.moveTo(x2, y2)
                path.lineTo(x2 - al * cos(ang - 0.45f), y2 - al * sin(ang - 0.45f))
                path.moveTo(x2, y2)
                path.lineTo(x2 - al * cos(ang + 0.45f), y2 - al * sin(ang + 0.45f))
                c.drawPath(path, stroke)
                drawLabel(c, b.label, x, y - r * 0.7f)
            }
            BindType.STICK -> {
                if (filled) c.drawCircle(x, y, r, fill)
                c.drawCircle(x, y, r, stroke)
                c.drawCircle(x, y, r * 0.35f, stroke)
                drawKnob(c, index, x, y, r, a)
                drawLabel(c, b.label, x, y - r - 6f * dens)
            }
            BindType.CAMERA -> {
                stroke.pathEffect = DashPathEffect(floatArrayOf(14f * dens, 8f * dens), 0f)
                if (filled) c.drawCircle(x, y, r, fill)
                c.drawCircle(x, y, r, stroke)
                stroke.pathEffect = null
                drawKnob(c, index, x, y, r, a)
                drawLabel(c, b.label, x, y)
            }
            else -> {
                if (filled) c.drawCircle(x, y, r, fill)
                c.drawCircle(x, y, r, stroke)
                drawLabel(c, b.label, x, y)
            }
        }
        if (editMode && b.id == selectedId && b.type != BindType.DPAD && b.type != BindType.SWIPE) {
            // маркер изменения размера
            c.drawCircle(x + r, y, 8f * dens, fill.apply { color = stroke.color })
        }
    }

    private fun drawLabel(c: Canvas, s: String, x: Float, y: Float) {
        if (s.isEmpty()) return
        text.color = stroke.color
        c.drawText(s, x, y + text.textSize * 0.35f, text)
    }

    private fun drawGrid(c: Canvas, w: Float, h: Float) {
        val p = stroke
        val oldColor = p.color
        val oldW = p.strokeWidth
        p.color = 0x33FFFFFF
        p.strokeWidth = 1f
        for (i in 1 until GRID) {
            c.drawLine(w * i / GRID, 0f, w * i / GRID, h, p)
            c.drawLine(0f, h * i / GRID, w, h * i / GRID, p)
        }
        p.color = oldColor
        p.strokeWidth = oldW
    }

    private fun withAlpha(color: Int, a: Int): Int = (color and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    companion object {
        const val GRID = 20
    }
}
