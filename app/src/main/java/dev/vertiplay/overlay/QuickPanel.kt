package dev.vertiplay.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.WindowManager
import dev.vertiplay.R
import dev.vertiplay.data.Preset
import dev.vertiplay.data.Settings
import dev.vertiplay.databinding.OverlayQuickPanelBinding
import dev.vertiplay.service.Actions
import dev.vertiplay.service.DisplayUtil
import dev.vertiplay.shizuku.ShizukuManager

/**
 * Быстрая панель поверх игры (плавающая кнопка → тап). Только управление маппингом:
 * видимость кнопок, пауза, правка раскладки, возврат в приложение (в т.ч. с закрытием игры), шторка/быстрые настройки,
 * индикатор и аварийный сброс экрана.
 *
 * Настройки обрезки экрана (ползунок высоты, «−1 px / +1 px / Сброс / Сохранить») и ряд пресетов
 * (в т.ч. кнопка «Вертикаль», которая только выбирала уже активный пресет) отсюда убраны:
 * размер экрана задаётся в самом пресете в приложении VertiPlay.
 */
class QuickPanel(private val ctx: Context, private val wm: WindowManager, private val ctl: OverlayController) {
    private val themed = ContextThemeWrapper(ctx, R.style.Theme_VertiPlay_Overlay)
    private val b = OverlayQuickPanelBinding.inflate(LayoutInflater.from(themed))
    private val st = Settings.get(ctx)
    private var shown = false

    val isShown: Boolean get() = shown

    init {
        b.btnPanelClose.setOnClickListener { hide() }
        b.swShowButtons.setOnCheckedChangeListener { _, checked ->
            st.allHidden = !checked
            ctl.refreshButtons()
        }
        b.btnPause.setOnClickListener {
            Actions.togglePause(ctx)
            updatePauseLabel()
            ctl.updateFloating()
        }
        b.btnEditLayout.setOnClickListener { hide(); ctl.startEditor() }
        b.btnBackApp.setOnClickListener { hide(); Actions.openApp(ctx) }
        // Закрыть запущенную игру (force-stop через Shizuku) и вернуться в VertiPlay
        b.btnCloseGame.setOnClickListener { hide(); Actions.closeGameAndOpenApp(ctx, ctl.pkg) }
        // Обход «мёртвой» верхней зоны при уменьшенном экране: шторка открывается командой, а не свайпом
        b.btnShade.setOnClickListener { hide(); ShizukuManager.call("cmd statusbar expand-notifications") { } }
        b.btnQs.setOnClickListener { hide(); ShizukuManager.call("cmd statusbar expand-settings") { } }
        b.btnPanelReset.setOnClickListener {
            Actions.emergencyReset(ctx)
            ctl.manualCut = -1
        }
        b.root.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) { hide(); true } else false
        }
    }

    private fun updatePauseLabel() {
        b.btnPause.text = ctx.getString(if (st.paused) R.string.resume else R.string.pause)
    }

    fun updateIndicator(text: String) {
        if (shown) b.tvIndicator.text = text
    }

    @Suppress("UNUSED_PARAMETER")
    fun show(p: Preset?, pkgLabel: String) {
        if (shown) return
        val size = DisplayUtil.size(ctx)
        b.tvPanelTitle.text = pkgLabel
        b.swShowButtons.isChecked = !st.allHidden
        updatePauseLabel()
        val maxW = (size[0] - DisplayUtil.dp(ctx, 24f)).coerceAtMost(DisplayUtil.dp(ctx, 400f))
        val w = (maxW * st.panelWidthPct / 100f).toInt()
        val lp = WindowManager.LayoutParams(
            w, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )
        applyPosition(lp, size[1])
        lp.title = "VertiPlayPanel"
        try {
            wm.addView(b.root, lp)
            shown = true
        } catch (e: Throwable) {
            dev.vertiplay.diag.Logger.e("panel", "addView: ${e.message}")
        }
    }

    /**
     * Положение окна панели. «Авто»: пока экран не обрезан, надетый геймпад закрывает низ экрана,
     * поэтому панель поднимается вверх; при обрезанном экране остаётся по центру.
     * Смещение — в % высоты экрана: от верхнего/нижнего края, а для «по центру» — вверх от центра.
     */
    private fun applyPosition(lp: WindowManager.LayoutParams, screenH: Int) {
        val mode = when (st.panelPos) {
            0 -> if (st.resizeActive) 2 else 1
            else -> st.panelPos
        }
        val off = (screenH * st.panelOffsetPct / 100f).toInt()
        when (mode) {
            1 -> { lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; lp.y = off }
            3 -> { lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; lp.y = off }
            else -> { lp.gravity = Gravity.CENTER; lp.y = if (st.panelPos == 0) 0 else -off }
        }
    }

    fun hide() {
        if (!shown) return
        try { wm.removeView(b.root) } catch (_: Throwable) { }
        shown = false
    }
}
