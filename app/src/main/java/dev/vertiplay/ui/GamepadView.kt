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
 * Сверху по центру — индикатор заряда (если геймпад его сообщает).
 *
 * Верхний ряд (слева направо): LB · LT · RT · RB — триггеры стоят рядом со своими бамперами.
 *
 * Рисуем в «виртуальной» сетке 100 × 62 и масштабируем её целиком (одинаково по обеим осям) —
 * поэтому элементы не наезжают друг на друга при любой ширине экрана. Расстановка рассчитана с зазорами:
 * левый стик / крестовина / правый стик / ABXY / центральные кнопки не пересекаются.
 *
 * Имена: кнопки A B X Y LB RB LT RT L3 R3 SELECT START MODE UP DOWN LEFT RIGHT;
 * оси (−1..1): LX LY RX RY, триггеры LT RT (0..1), хат HX HY (−1/0/1).
 */
class GamepadView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    private val down = HashSet<String>()
    private val axis = HashMap<String, Float>()
    private var batteryPct = -1
    private var charging = false

    private val dens = ctx.resources.displayMetrics.density
    private val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.GRAY)
    private val primary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary, Color.CYAN)

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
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
        letterSpacing = 0.06f   // чтобы соседние буквы не сливались
    }
    private val rect = RectF()

    fun setDown(name: String, on: Boolean) {
        if (on) down.add(name) else down.remove(name)
        invalidate()
    }

    fun isDown(name: String): Boolean = name in down

    fun setAxis(name: String, v: Float) {
        if (abs(v) < 0.02f) axis.remove(name) else axis[name] = v
        invalidate()
    }

    /** percent < 0 — уровень неизвестен (индикатор не рисуется). */
    fun setBattery(percent: Int, isCharging: Boolean) {
        if (percent == batteryPct && isCharging == charging) return
        batteryPct = percent; charging = isCharging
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
        val hh = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else (width * VH / VW).toInt()
        setMeasuredDimension(width, hh)
    }

    override fun onDraw(c: Canvas) {
        val s = min(width / VW, height / VH)
        if (s <= 0f) return
        c.save()
        c.translate((width - VW * s) / 2f, (height - VH * s) / 2f)
        c.scale(s, s)
        line.strokeWidth = 1.4f * dens / s

        // корпус
        rect.set(6f, 12f, 94f, 60f)
        c.drawRoundRect(rect, 14f, 14f, line)

        // верхний ряд: LB · LT · RT · RB (триггеры — горизонтальные шкалы рядом с бамперами)
        shoulder(c, "LB", 4f, 1f, 25f, 9.6f)
        trigger(c, "LT", 27f, 1f, 48f, 9.6f)
        trigger(c, "RT", 52f, 1f, 73f, 9.6f)
        shoulder(c, "RB", 75f, 1f, 96f, 9.6f)

        // стики
        stick(c, "L3", "LX", "LY", 21f, 27f, 9.5f)
        stick(c, "R3", "RX", "RY", 62f, 47f, 10f)

        // крестовина
        dpad(c, 36f, 47f, 9f)

        // ABXY (ромб)
        round(c, "Y", 79f, 19f, 4.8f, "Y")
        round(c, "A", 79f, 35f, 4.8f, "A")
        round(c, "X", 71f, 27f, 4.8f, "X")
        round(c, "B", 87f, 27f, 4.8f, "B")

        // центральные кнопки: подписи целиком, внутри «таблеток»
        pill(c, "MODE", 41f, 20.5f, 59f, 26.5f, "MODE")
        pill(c, "SELECT", 32.5f, 29.5f, 49f, 35.5f, "SELECT")
        pill(c, "START", 51f, 29.5f, 67.5f, 35.5f, "START")

        battery(c)
        c.restore()
    }

    private fun paintFor(pressed: Boolean) = if (pressed) fillOn else fillOff

    /** Подпись, выровненная по центру (cx, cy) независимо от шрифта. */
    private fun label(c: Canvas, s: String, cx: Float, cy: Float, size: Float, pressed: Boolean = false, maxW: Float = 0f) {
        if (s.isEmpty()) return
        text.textSize = size
        if (maxW > 0f) {   // подпись должна целиком влезать в кнопку
            val w = text.measureText(s)
            if (w > maxW) text.textSize = size * maxW / w
        }
        text.color = if (pressed) Color.BLACK else ColorUtils.setAlphaComponent(onSurface, 210)
        val fm = text.fontMetrics
        c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, text)
    }

    private fun round(c: Canvas, name: String, cx: Float, cy: Float, r: Float, caption: String) {
        val p = on(name)
        c.drawCircle(cx, cy, r, paintFor(p))
        c.drawCircle(cx, cy, r, line)
        label(c, caption, cx, cy, r * 1.15f, p)
    }

    /** Бампер (LB / RB): таблетка с подписью по центру. */
    private fun shoulder(c: Canvas, name: String, l: Float, t: Float, r: Float, b: Float) = pill(c, name, l, t, r, b, name)

    /** Таблетка-кнопка с подписью внутри; подпись автоматически сжимается, чтобы влезть целиком. */
    private fun pill(c: Canvas, name: String, l: Float, t: Float, r: Float, b: Float, caption: String) {
        val p = on(name)
        val rad = if (b - t < 7f) 1.8f else (b - t) / 2f   // низкие кнопки — со скруглёнными углами, чтобы тексту хватало места
        rect.set(l, t, r, b)
        c.drawRoundRect(rect, rad, rad, paintFor(p))
        c.drawRoundRect(rect, rad, rad, line)
        label(c, caption, (l + r) / 2f, (t + b) / 2f, (b - t) * 0.62f, p, (r - l) - minOf(rad, 2.2f) * 2f)
    }

    /** Триггер (LT / RT) — горизонтальная шкала: заливка слева направо пропорциональна нажатию, подпись по центру. */
    private fun trigger(c: Canvas, name: String, l: Float, t: Float, r: Float, b: Float) {
        val v = if (on(name)) 1f else ax(name).coerceIn(0f, 1f)
        val rad = (b - t) / 2f
        rect.set(l, t, r, b)
        c.drawRoundRect(rect, rad, rad, fillOff)
        if (v > 0.02f) {
            c.save()
            c.clipRect(l, t, l + (r - l) * v, b)
            c.drawRoundRect(rect, rad, rad, fillOn)
            c.restore()
        }
        c.drawRoundRect(rect, rad, rad, line)
        label(c, name, (l + r) / 2f, (t + b) / 2f, (b - t) * 0.62f, v > 0.5f, (r - l) - rad)
    }

    private fun stick(c: Canvas, btn: String, nx: String, ny: String, cx: Float, cy: Float, r: Float) {
        val p = on(btn)
        c.drawCircle(cx, cy, r, fillOff)
        c.drawCircle(cx, cy, r, line)
        val dx = ax(nx).coerceIn(-1f, 1f)
        val dy = ax(ny).coerceIn(-1f, 1f)
        val kx = cx + dx * r * 0.45f
        val ky = cy + dy * r * 0.45f
        val moved = abs(dx) > 0.05f || abs(dy) > 0.05f
        c.drawCircle(kx, ky, r * 0.5f, paintFor(p || moved))
        c.drawCircle(kx, ky, r * 0.5f, line)
        label(c, if (btn == "L3") "L" else "R", kx, ky, r * 0.5f, p || moved)
    }

    /** Крестовина: четыре независимых «луча» вокруг центрального квадрата — лучи не пересекаются. */
    private fun dpad(c: Canvas, cx: Float, cy: Float, r: Float) {
        val a = r * 0.33f   // половина ширины луча
        val g = 0.5f        // зазор между лучом и центром
        val dirs = arrayOf("UP", "DOWN", "LEFT", "RIGHT")
        for (d in dirs) {
            when (d) {
                "UP" -> rect.set(cx - a, cy - r, cx + a, cy - a - g)
                "DOWN" -> rect.set(cx - a, cy + a + g, cx + a, cy + r)
                "LEFT" -> rect.set(cx - r, cy - a, cx - a - g, cy + a)
                else -> rect.set(cx + a + g, cy - a, cx + r, cy + a)
            }
            val p = dpadOn(d)
            c.drawRoundRect(rect, a * 0.45f, a * 0.45f, paintFor(p))
            c.drawRoundRect(rect, a * 0.45f, a * 0.45f, line)
            val sym = when (d) { "UP" -> "▲"; "DOWN" -> "▼"; "LEFT" -> "◀"; else -> "▶" }
            label(c, sym, rect.centerX(), rect.centerY(), a * 0.95f, p)
        }
        rect.set(cx - a, cy - a, cx + a, cy + a)
        c.drawRoundRect(rect, a * 0.45f, a * 0.45f, fillOff)
        c.drawRoundRect(rect, a * 0.45f, a * 0.45f, line)
    }

    /** Значок батареи с процентом заряда (вверху корпуса, по центру). */
    private fun battery(c: Canvas) {
        if (batteryPct < 0) return
        val pct = batteryPct.coerceIn(0, 100)
        val col = when {
            pct <= 15 -> 0xFFEF5350.toInt()
            pct <= 35 -> 0xFFFFCA28.toInt()
            else -> 0xFF66BB6A.toInt()
        }
        val l = 41f; val t = 13.6f; val w = 8.4f; val h = 4.4f
        rect.set(l, t, l + w, t + h)
        c.drawRoundRect(rect, 1f, 1f, line)
        rect.set(l + w, t + h * 0.3f, l + w + 0.9f, t + h * 0.7f) // «носик»
        c.drawRect(rect, fillOff)
        c.drawRect(rect, line)
        val fillW = (w - 1f) * pct / 100f
        if (fillW > 0f) {
            val old = fillOn.color
            fillOn.color = col
            rect.set(l + 0.5f, t + 0.5f, l + 0.5f + fillW, t + h - 0.5f)
            c.drawRoundRect(rect, 0.6f, 0.6f, fillOn)
            fillOn.color = old
        }
        label(c, (if (charging) "⚡" else "") + "$pct%", l + w + 6.6f, t + h / 2f, 3.6f)
    }

    private companion object {
        const val VW = 100f
        const val VH = 62f
    }
}
