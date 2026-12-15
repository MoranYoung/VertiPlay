package dev.vertiplay.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import dev.vertiplay.R
import dev.vertiplay.diag.Logger
import dev.vertiplay.service.DisplayUtil

/**
 * Предпросмотр обрезки экрана поверх всего: в ВЕРХНЕЙ половине — панель с ползунком,
 * который заливает чёрным НИЖНЮЮ часть экрана снизу вверх. Надеваете геймпад, двигаете ползунок
 * (или тянете пальцем по чёрной области) до верхнего края контроллера — получаете нужную обрезку
 * в px / % / мм. Само разрешение при этом НЕ меняется, поэтому предпросмотр безопасен.
 *
 * @param maxCut верхняя граница обрезки в px (обычно половина физической высоты)
 * @param refH   физическая высота экрана в px (для расчёта процентов)
 */
class CutPreviewOverlay(
    private val ctx: Context,
    private val maxCut: Int,
    private val refH: Int,
    initial: Int,
    private val onClose: (applied: Boolean, cut: Int) -> Unit
) {
    private val wm: WindowManager = ctx.getSystemService(WindowManager::class.java)
    private val themed = ContextThemeWrapper(ctx, R.style.Theme_VertiPlay_Overlay)
    private val dens = ctx.resources.displayMetrics.density
    private var cut = initial.coerceIn(0, maxCut)
    private var root: FrameLayout? = null
    private var blackBox: FrameLayout? = null
    private var edge: View? = null
    private var seek: SeekBar? = null
    private var tv: TextView? = null
    private var screenH = 0

    val isShown: Boolean get() = root != null

    private fun dp(v: Float) = (v * dens + 0.5f).toInt()

    fun show(): Boolean {
        if (root != null) return true
        if (!android.provider.Settings.canDrawOverlays(ctx)) return false
        val sz = DisplayUtil.size(ctx)
        screenH = sz[1]

        val r = FrameLayout(themed)
        r.setOnTouchListener { v, e ->
            // Тянуть линию можно пальцем в нижней половине экрана
            if ((e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_MOVE) && e.y > v.height / 2f) {
                set((v.height - e.y).toInt())
                true
            } else true
        }

        val box = FrameLayout(themed)
        box.setBackgroundColor(Color.BLACK)
        val label = TextView(themed)
        label.text = ctx.getString(R.string.preview_controller)
        label.setTextColor(0xFFB0B0B0.toInt())
        label.textSize = 14f
        box.addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        r.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))

        val line = View(themed)
        line.setBackgroundColor(0xFFFFB74D.toInt())
        r.addView(line, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2f), Gravity.BOTTOM))

        // ---- панель в верхней половине ----
        val card = LinearLayout(themed)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
        card.background = GradientDrawable().apply {
            setColor(0xEE202124.toInt()); cornerRadius = dp(16f).toFloat()
        }
        val title = TextView(themed)
        title.text = ctx.getString(R.string.preview_title)
        title.setTextColor(Color.WHITE); title.textSize = 16f
        card.addView(title)

        val hint = TextView(themed)
        hint.text = ctx.getString(R.string.preview_hint)
        hint.setTextColor(0xFFB0B0B0.toInt()); hint.textSize = 12f
        card.addView(hint)

        val value = TextView(themed)
        value.setTextColor(0xFFFFB74D.toInt()); value.textSize = 15f
        value.setPadding(0, dp(6f), 0, 0)
        card.addView(value)

        val sb = SeekBar(themed)
        sb.max = maxCut
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) set(p) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        card.addView(sb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)))

        val fine = LinearLayout(themed)
        fine.orientation = LinearLayout.HORIZONTAL
        fine.addView(btn("−1", false) { set(cut - 1) }, LinearLayout.LayoutParams(0, dp(48f), 1f))
        fine.addView(btn("+1", false) { set(cut + 1) }, LinearLayout.LayoutParams(0, dp(48f), 1f).also { it.marginStart = dp(6f) })
        fine.addView(btn("−10", false) { set(cut - 10) }, LinearLayout.LayoutParams(0, dp(48f), 1f).also { it.marginStart = dp(6f) })
        fine.addView(btn("+10", false) { set(cut + 10) }, LinearLayout.LayoutParams(0, dp(48f), 1f).also { it.marginStart = dp(6f) })
        card.addView(fine)

        val act = LinearLayout(themed)
        act.orientation = LinearLayout.HORIZONTAL
        act.addView(btn(ctx.getString(R.string.preview_cancel), false) { close(false) }, LinearLayout.LayoutParams(0, dp(52f), 1f))
        act.addView(btn(ctx.getString(R.string.preview_apply), true) { close(true) }, LinearLayout.LayoutParams(0, dp(52f), 1f).also { it.marginStart = dp(6f) })
        card.addView(act, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(6f) })

        r.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).also {
            it.setMargins(dp(10f), dp(36f), dp(10f), 0)
        })

        val lp = WindowManager.LayoutParams(
            sz[0], sz[1], 0, 0, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.title = "VertiPlayCutPreview"
        try {
            wm.addView(r, lp)
        } catch (e: Throwable) {
            Logger.e("preview", "addView: ${e.message}")
            return false
        }
        root = r; blackBox = box; edge = line; seek = sb; tv = value
        set(cut)
        return true
    }

    private fun btn(text: String, primary: Boolean, click: () -> Unit): MaterialButton {
        val b = MaterialButton(
            themed, null,
            if (primary) com.google.android.material.R.attr.materialButtonStyle
            else com.google.android.material.R.attr.materialButtonOutlinedStyle
        )
        b.text = text
        b.isAllCaps = false
        b.insetTop = 0; b.insetBottom = 0
        b.setOnClickListener { click() }
        return b
    }

    private fun set(v: Int) {
        cut = v.coerceIn(0, maxCut)
        val box = blackBox ?: return
        val h = cut.coerceAtMost(screenH)
        box.layoutParams = (box.layoutParams as FrameLayout.LayoutParams).also { it.height = h }
        edge?.let { e -> e.layoutParams = (e.layoutParams as FrameLayout.LayoutParams).also { it.bottomMargin = h } }
        if (seek?.progress != cut) seek?.progress = cut
        val ydpi = DisplayUtil.metrics(ctx).ydpi
        val mm = cut / ydpi * 25.4f
        val pct = if (refH > 0) cut * 100f / refH else 0f
        tv?.text = ctx.getString(R.string.preview_value, cut, pct, mm, (refH - cut).coerceAtLeast(0))
    }

    private fun close(applied: Boolean) {
        val v = cut
        dismiss()
        onClose(applied, v)
    }

    fun dismiss() {
        root?.let { try { wm.removeView(it) } catch (_: Throwable) { } }
        root = null; blackBox = null; edge = null; seek = null; tv = null
    }
}
