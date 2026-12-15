package dev.vertiplay.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.SeekBar
import com.google.android.material.button.MaterialButton
import dev.vertiplay.R
import dev.vertiplay.data.JsonStore
import dev.vertiplay.data.Preset
import dev.vertiplay.data.Settings
import dev.vertiplay.databinding.OverlayQuickPanelBinding
import dev.vertiplay.service.Actions
import dev.vertiplay.service.DisplayUtil
import dev.vertiplay.service.ProfileSync
import dev.vertiplay.shizuku.ShizukuManager
import org.json.JSONObject

/**
 * Быстрая панель: ползунок высоты экрана с живым применением (троттлинг), диалог отката 10 с,
 * видимость, пресеты, пауза, правка раскладки, возврат в приложение, индикаторы, аварийный сброс.
 */
class QuickPanel(private val ctx: Context, private val wm: WindowManager, private val ctl: OverlayController) {
    private val themed = ContextThemeWrapper(ctx, R.style.Theme_VertiPlay_Overlay)
    private val b = OverlayQuickPanelBinding.inflate(LayoutInflater.from(themed))
    private val st = Settings.get(ctx)
    private val store = JsonStore.get(ctx)
    private val main = Handler(Looper.getMainLooper())
    private var shown = false
    private var maxCut = 1200
    private var curCut = 0
    private var origCut = 0
    private var wantCut = -1
    private var applyScheduled = false
    private var confirmLeft = 0
    private var preset: Preset? = null

    val isShown: Boolean get() = shown

    private val applyRun = Runnable {
        applyScheduled = false
        val v = wantCut
        if (v >= 0) {
            val comp = preset?.compDensity ?: false
            ShizukuManager.async { it.applyScreenCut(v, comp) }
        }
    }

    private val confirmRun = object : Runnable {
        override fun run() {
            if (confirmLeft <= 0) return
            confirmLeft--
            if (confirmLeft == 0) {
                // откат на исходное значение
                b.rowConfirm.visibility = View.GONE
                setCut(origCut, fromUser = false)
                return
            }
            b.tvConfirm.text = ctx.getString(R.string.keep_size_q, confirmLeft)
            main.postDelayed(this, 1000)
        }
    }

    init {
        b.btnPanelClose.setOnClickListener { hide() }
        b.sbHeight.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) setCut(p, true)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        b.btnHMinus.setOnClickListener { setCut(curCut - 1, true) }
        b.btnHPlus.setOnClickListener { setCut(curCut + 1, true) }
        b.btnHReset.setOnClickListener {
            val p = preset
            setCut(p?.effectiveCut ?: 0, true)
        }
        b.btnHSave.setOnClickListener {
            val p = preset
            if (p != null) {
                p.cutPx = curCut
                if (curCut > 0) p.screenEnabled = true
                store.save(p)
                ProfileSync.pushAll(ctx)
            }
            keepConfirmed()
        }
        b.btnConfirmKeep.setOnClickListener { keepConfirmed() }
        b.swShowButtons.setOnCheckedChangeListener { _, checked ->
            st.allHidden = !checked
            ctl.refreshButtons()
        }
        b.btnShowZones.setOnClickListener { ctl.showZones(3000) }
        b.btnPause.setOnClickListener {
            Actions.togglePause(ctx)
            updatePauseLabel()
            ctl.updateFloating()
        }
        b.btnEditLayout.setOnClickListener { hide(); ctl.startEditor() }
        b.btnBackApp.setOnClickListener { hide(); Actions.openApp(ctx) }
        // Обход «мёртвой» верхней зоны при уменьшенном экране: шторка открывается командой, а не свайпом
        b.btnShade.setOnClickListener { hide(); ShizukuManager.call("cmd statusbar expand-notifications") { } }
        b.btnQs.setOnClickListener { hide(); ShizukuManager.call("cmd statusbar expand-settings") { } }
        b.btnPanelReset.setOnClickListener {
            Actions.emergencyReset(ctx)
            curCut = 0; origCut = 0
            b.sbHeight.progress = 0
            updateLabel()
            b.rowConfirm.visibility = View.GONE
            confirmLeft = 0
        }
        b.root.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_OUTSIDE) { hide(); true } else false
        }
    }

    private fun keepConfirmed() {
        confirmLeft = 0
        main.removeCallbacks(confirmRun)
        b.rowConfirm.visibility = View.GONE
        origCut = curCut
    }

    /** Установить высоту обрезки (px). Живое применение не чаще порога троттлинга. */
    private fun setCut(v: Int, fromUser: Boolean) {
        val c = v.coerceIn(0, maxCut)
        if (fromUser && confirmLeft == 0 && c != curCut) {
            origCut = curCut
            confirmLeft = 10
            b.rowConfirm.visibility = View.VISIBLE
            b.tvConfirm.text = ctx.getString(R.string.keep_size_q, confirmLeft)
            main.removeCallbacks(confirmRun)
            main.postDelayed(confirmRun, 1000)
        }
        curCut = c
        if (b.sbHeight.progress != c) b.sbHeight.progress = c
        updateLabel()
        ctl.manualCut = c
        wantCut = c
        if (!applyScheduled) {
            applyScheduled = true
            main.postDelayed(applyRun, st.tuneThrottleMs.toLong())
        }
    }

    private fun updateLabel() {
        val m = DisplayUtil.metrics(ctx)
        val pct = if (maxCut > 0) curCut * 100f / (maxCut * 2) else 0f
        val mm = curCut / m.ydpi * 25.4f
        b.tvHeightValue.text = ctx.getString(R.string.cut_fmt, curCut, mm, pct)
    }

    private fun updatePauseLabel() {
        b.btnPause.text = ctx.getString(if (st.paused) R.string.resume else R.string.pause)
    }

    fun updateIndicator(text: String) {
        if (shown) b.tvIndicator.text = text
    }

    fun show(p: Preset?, pkgLabel: String) {
        if (shown) return
        preset = p
        val portraitCut = p?.effectiveCut ?: 0
        curCut = if (ctl.manualCut >= 0) ctl.manualCut else portraitCut
        origCut = curCut
        val size = DisplayUtil.size(ctx)
        val rotated = DisplayUtil.rotation(ctx) % 2 == 1
        // оценка физической высоты: текущая логическая + применённая обрезка
        val natH = if (rotated) size[0] else size[1]
        maxCut = ((natH + curCut) / 2).coerceAtLeast(100)
        b.sbHeight.max = maxCut
        b.sbHeight.progress = curCut
        b.tvPanelTitle.text = pkgLabel
        b.swShowButtons.isChecked = !st.allHidden
        updateLabel()
        updatePauseLabel()
        fillPresets()
        b.rowConfirm.visibility = View.GONE
        confirmLeft = 0
        // уточнить физическую высоту через сервис
        ShizukuManager.async { s ->
            try {
                val o = JSONObject(s.getDisplayInfo())
                val ph = o.optInt("physH", 0)
                if (ph > 0) main.post { maxCut = ph / 2; b.sbHeight.max = maxCut; b.sbHeight.progress = curCut; updateLabel() }
            } catch (_: Throwable) { }
        }
        val w = (size[0] - DisplayUtil.dp(ctx, 24f)).coerceAtMost(DisplayUtil.dp(ctx, 400f))
        val lp = WindowManager.LayoutParams(
            w, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.CENTER
        lp.title = "VertiPlayPanel"
        try {
            wm.addView(b.root, lp)
            shown = true
        } catch (e: Throwable) {
            dev.vertiplay.diag.Logger.e("panel", "addView: ${e.message}")
        }
    }

    private fun fillPresets() {
        b.rowPresets.removeAllViews()
        val pkg = ctl.pkg
        val ap = store.profile(pkg)
        for (p in store.presets(pkg)) {
            val btn = MaterialButton(themed, null, if (p.id == ap.activePresetId) com.google.android.material.R.attr.materialButtonStyle else com.google.android.material.R.attr.materialButtonOutlinedStyle)
            btn.text = p.name
            btn.isAllCaps = false
            btn.setOnClickListener {
                Actions.selectPreset(ctx, p.id)
                hide()
            }
            b.rowPresets.addView(btn)
        }
    }

    fun hide() {
        if (!shown) return
        main.removeCallbacks(applyRun)
        main.removeCallbacks(confirmRun)
        applyScheduled = false
        if (confirmLeft > 0) {
            // панель закрыта без подтверждения — откат
            confirmLeft = 0
            val v = origCut
            ctl.manualCut = v
            ShizukuManager.async { it.applyScreenCut(v, preset?.compDensity ?: false) }
        }
        try { wm.removeView(b.root) } catch (_: Throwable) { }
        shown = false
    }
}
