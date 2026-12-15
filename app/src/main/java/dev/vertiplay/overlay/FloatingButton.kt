package dev.vertiplay.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs

/**
 * Плавающая кнопка: перетаскивание, прилипание к краю, тап — панель, двойной тап — пауза,
 * долгое нажатие — скрыть на N минут. В покое становится полупрозрачной.
 */
class FloatingButton(
    ctx: Context,
    private val wm: WindowManager,
    val lp: WindowManager.LayoutParams,
    private val listener: Listener
) : View(ctx) {

    interface Listener {
        fun onTap()
        fun onDoubleTap()
        fun onLongPress()
        fun onMoved(x: Int, y: Int)
    }

    var paused = false
        set(v) { field = v; invalidate() }
    var idleAlpha = 0.5f
    var screenW = 1080
    var screenH = 2400
    var edgeInset = 0

    /** 0 — круглая плавающая кнопка, 1 — боковая вкладка слева, 2 — боковая вкладка справа. */
    var tabStyle = 0

    private val main = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xE61A2129.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * ctx.resources.displayMetrics.density }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    private var sx = 0f
    private var sy = 0f
    private var slx = 0
    private var sly = 0
    private var dragging = false
    private var longFired = false
    private var lastTap = 0L

    private val longRun = Runnable { longFired = true; listener.onLongPress() }
    private val tapRun = Runnable { listener.onTap() }
    private val idleRun = Runnable { animate().alpha(idleAlpha).setDuration(250).start() }

    init {
        alpha = idleAlpha
    }

    fun touchIdle() {
        main.removeCallbacks(idleRun)
        animate().cancel()
        alpha = 1f
        main.postDelayed(idleRun, 3000)
    }

    private val rect = RectF()

    /** X окна для вкладки: вплотную к своему краю экрана. */
    fun tabX(): Int = if (tabStyle == 1) 0 else (screenW - lp.width).coerceAtLeast(0)

    override fun onDraw(c: Canvas) {
        if (tabStyle != 0) {
            drawTab(c)
            return
        }
        val r = minOf(width, height) / 2f
        c.drawCircle(r, r, r - ring.strokeWidth, bg)
        ring.color = if (paused) 0xFFFFB74D.toInt() else 0xFF4FC3F7.toInt()
        c.drawCircle(r, r, r - ring.strokeWidth, ring)
        txt.color = ring.color
        txt.textSize = r * 0.9f
        c.drawText(if (paused) "II" else "V", r, r + txt.textSize * 0.35f, txt)
    }

    private fun drawTab(c: Canvas) {
        val sw = ring.strokeWidth
        rect.set(sw, sw, width - sw, height - sw)
        val rad = width / 2f
        c.drawRoundRect(rect, rad, rad, bg)
        ring.color = if (paused) 0xFFFFB74D.toInt() else 0xFF4FC3F7.toInt()
        c.drawRoundRect(rect, rad, rad, ring)
        txt.color = ring.color
        txt.textSize = width * 0.9f
        val glyph = if (paused) "II" else if (tabStyle == 1) "›" else "‹"
        c.drawText(glyph, width / 2f, height / 2f + txt.textSize * 0.33f, txt)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchIdle()
                sx = e.rawX; sy = e.rawY; slx = lp.x; sly = lp.y
                dragging = false; longFired = false
                main.postDelayed(longRun, 700)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - sx
                val dy = e.rawY - sy
                if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                    dragging = true
                    main.removeCallbacks(longRun)
                }
                if (dragging) {
                    lp.x = if (tabStyle != 0) tabX()
                    else (slx + dx).toInt().coerceIn(0, (screenW - lp.width).coerceAtLeast(0))
                    lp.y = (sly + dy).toInt().coerceIn(0, (screenH - lp.height).coerceAtLeast(0))
                    try { wm.updateViewLayout(this, lp) } catch (_: Throwable) { }
                }
            }
            MotionEvent.ACTION_UP -> {
                main.removeCallbacks(longRun)
                touchIdle()
                if (dragging) {
                    snap()
                } else if (!longFired) {
                    val now = System.currentTimeMillis()
                    if (now - lastTap < 280) {
                        main.removeCallbacks(tapRun)
                        lastTap = 0
                        listener.onDoubleTap()
                    } else {
                        lastTap = now
                        main.postDelayed(tapRun, 280)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> main.removeCallbacks(longRun)
        }
        return true
    }

    /** Прилипание к ближайшему вертикальному краю с учётом отступа от жестов. */
    private fun snap() {
        if (tabStyle != 0) {
            // вкладка двигается только вдоль своего края
            lp.x = tabX()
            try { wm.updateViewLayout(this, lp) } catch (_: Throwable) { }
            listener.onMoved(lp.x, lp.y)
            return
        }
        val left = lp.x + lp.width / 2 < screenW / 2
        val target = if (left) edgeInset else (screenW - lp.width - edgeInset).coerceAtLeast(0)
        val from = lp.x
        ValueAnimator.ofInt(from, target).apply {
            duration = 160
            addUpdateListener {
                lp.x = it.animatedValue as Int
                try { wm.updateViewLayout(this@FloatingButton, lp) } catch (_: Throwable) { }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    listener.onMoved(lp.x, lp.y)
                }
            })
            start()
        }
    }

    fun release() {
        main.removeCallbacksAndMessages(null)
        animate().cancel()
    }
}
