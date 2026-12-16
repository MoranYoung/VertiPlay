package dev.vertiplay.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import kotlin.math.abs
import kotlin.math.min

/**
 * Схема геймпада для диагностики: нажатые кнопки подсвечиваются, стики показывают отклонение,
 * триггеры — степень нажатия, крестовина — любое сочетание направлений (в т.ч. диагонали).
 *
 * Имена: кнопки A B X Y LB RB LT RT L3 R3 SELECT START MODE UP DOWN LEFT RIGHT;
 * оси (−1..1): LX LY RX RY, триггеры LT RT (0..1), хат HX HY (−1/0/1).
 */
class GamepadView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    private val down = HashSet<String>()
    private val axis = HashMap<String, Float>()

    private val dens = ctx.resources.displayMetrics.density
    private val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.GRAY)
    private val primary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary, Color.CYAN)

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * dens
        color = ColorUtils.setAlphaComponent(onSurface, 150)
    }
    private val fillOff = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ColorUtils.setAlphaComponent(onSurface, 28)
    }
    private val fillOn = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = primary
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val rect = RectF()

    fun setDown(name: String, on: Boolean) {
        if (on) down.add(name) else down.remove(name)
        invalidate()
    }

    fun setAxis(name: String, v: Float) {
        if (abs(v) < 0.02f) axis.remove(name) else axis[name] = v
        invalidate()
    }

    fun clear() {
        down.clear(); axis.clear()
        invalidate()
    }

    private fun on(n: String) = n in down
    private fun ax(n: String) = axis[n] ?: 0f

    private fun dpadOn(dir: String): Boolean = when (dir) {
        "UP" -> on("UP") || ax("HY") < -0.5f
        "DOWN" -> on("DOWN") || ax("HY") > 0.5f
        "LEFT" -> on("LEFT") || ax("HX") < -0.5f
        else -> on("RIGHT") || ax("HX") > 0.5f
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        val hh = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else (width * 0.52f).toInt()
        setMeasuredDimension(width, hh)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val u = min(w / 2f, h) // базовая единица масштаба
        fun x(f: Float) = f * w
        fun y(f: Float) = f * h

        // корпус
        rect.set(x(0.04f), y(0.14f), x(0.96f), y(0.96f))
        c.drawRoundRect(rect, u * 0.35f, u * 0.35f, line)

        // плечевые кнопки и триггеры
        shoulder(c, "LB", x(0.10f), y(0.03f), x(0.36f), y(0.16f))
        shoulder(c, "RB", x(0.64f), y(0.03f), x(0.90f), y(0.16f))
        trigger(c, "LT", x(0.03f), y(0.18f), x(0.07f), y(0.55f))
        trigger(c, "RT", x(0.93f), y(0.18f), x(0.97f), y(0.55f))

        // стики
        stick(c, "L3", "LX", "LY", x(0.24f), y(0.38f), u * 0.30f)
        stick(c, "R3", "RX", "RY", x(0.62f), y(0.68f), u * 0.30f)

        // крестовина
        dpad(c, x(0.40f), y(0.68f), u * 0.30f)

        // ABXY
        val fr = u * 0.12f
        round(c, "Y", x(0.80f), y(0.26f), fr, "Y")
        round(c, "A", x(0.80f), y(0.60f), fr, "A")
        round(c, "X", x(0.72f), y(0.43f), fr, "X")
        round(c, "B", x(0.88f), y(0.43f), fr, "B")

        // центральные
        round(c, "SELECT", x(0.43f), y(0.36f), u * 0.07f, "")
        round(c, "START", x(0.57f), y(0.36f), u * 0.07f, "")
        round(c, "MODE", x(0.50f), y(0.26f), u * 0.09f, "")
        label(c, "SEL", x(0.43f), y(0.36f) + u * 0.20f, u * 0.075f)
        label(c, "START", x(0.57f), y(0.36f) + u * 0.20f, u * 0.075f)
    }

    private fun paintFor(pressed: Boolean) = if (pressed) fillOn else fillOff

    private fun label(c: Canvas, s: String, cx: Float, cy: Float, size: Float, pressed: Boolean = false) {
        if (s.isEmpty()) return
        text.textSize = size
        text.color = if (pressed) Color.BLACK else ColorUtils.setAlphaComponent(onSurface, 200)
        c.drawText(s, cx, cy, text)
    }

    private fun round(c: Canvas, name: String, cx: Float, cy: Float, r: Float, caption: String) {
        val p = on(name)
        c.drawCircle(cx, cy, r, paintFor(p))
        c.drawCircle(cx, cy, r, line)
        label(c, caption, cx, cy + r * 0.35f, r * 1.0f, p)
    }

    private fun shoulder(c: Canvas, name: String, l: Float, t: Float, r: Float, b: Float) {
        val p = on(name)
        rect.set(l, t, r, b)
        c.drawRoundRect(rect, (b - t) / 2f, (b - t) / 2f, paintFor(p))
        c.drawRoundRect(rect, (b - t) / 2f, (b - t) / 2f, line)
        label(c, name, (l + r) / 2f, (t + b) / 2f + (b - t) * 0.22f, (b - t) * 0.62f, p)
    }

    /** Триггер — вертикальная шкала: заливка пропорциональна нажатию. */
    private fun trigger(c: Canvas, name: String, l: Float, t: Float, r: Float, b: Float) {
        val v = if (on(name)) 1f else ax(name).coerceIn(0f, 1f)
        rect.set(l, t, r, b)
        c.drawRoundRect(rect, (r - l) / 2f, (r - l) / 2f, fillOff)
        if (v > 0.02f) {
            rect.set(l, b - (b - t) * v, r, b)
            c.drawRoundRect(rect, (r - l) / 2f, (r - l) / 2f, fillOn)
        }
        rect.set(l, t, r, b)
        c.drawRoundRect(rect, (r - l) / 2f, (r - l) / 2f, line)
        label(c, name, (l + r) / 2f, t - 4f * dens, (r - l) * 0.9f)
    }

    private fun stick(c: Canvas, btn: String, nx: String, ny: String, cx: Float, cy: Float, r: Float) {
        val p = on(btn)
        c.drawCircle(cx, cy, r, fillOff)
        c.drawCircle(cx, cy, r, line)
        val dx = ax(nx).coerceIn(-1f, 1f)
        val dy = ax(ny).coerceIn(-1f, 1f)
        val kx = cx + dx * r * 0.55f
        val ky = cy + dy * r * 0.55f
        val moved = abs(dx) > 0.05f || abs(dy) > 0.05f
        c.drawCircle(kx, ky, r * 0.5f, paintFor(p || moved))
        c.drawCircle(kx, ky, r * 0.5f, line)
        label(c, if (btn == "L3") "L" else "R", kx, ky + r * 0.17f, r * 0.5f, p || moved)
    }

    private fun dpad(c: Canvas, cx: Float, cy: Float, r: Float) {
        val a = r * 0.36f // половина ширины «луча»
        val dirs = arrayOf("UP", "DOWN", "LEFT", "RIGHT")
        for (d in dirs) {
            when (d) {
                "UP" -> rect.set(cx - a, cy - r, cx + a, cy - a * 0.2f)
                "DOWN" -> rect.set(cx - a, cy + a * 0.2f, cx + a, cy + r)
                "LEFT" -> rect.set(cx - r, cy - a, cx - a * 0.2f, cy + a)
                else -> rect.set(cx + a * 0.2f, cy - a, cx + r, cy + a)
            }
            val p = dpadOn(d)
            c.drawRoundRect(rect, a * 0.4f, a * 0.4f, paintFor(p))
            c.drawRoundRect(rect, a * 0.4f, a * 0.4f, line)
            val s = when (d) { "UP" -> "▲"; "DOWN" -> "▼"; "LEFT" -> "◀"; else -> "▶" }
            label(c, s, rect.centerX(), rect.centerY() + a * 0.35f, a * 0.9f, p)
        }
        // центр
        c.drawCircle(cx, cy, a * 0.55f, fillOff)
    }
}
