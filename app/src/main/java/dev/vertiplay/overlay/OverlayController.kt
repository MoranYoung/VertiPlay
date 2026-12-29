package dev.vertiplay.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import dev.vertiplay.R
import dev.vertiplay.data.JsonStore
import dev.vertiplay.data.Preset
import dev.vertiplay.data.Settings
import dev.vertiplay.diag.Logger
import dev.vertiplay.service.Actions
import dev.vertiplay.service.DisplayUtil
import dev.vertiplay.service.ProfileSync
import dev.vertiplay.shizuku.ShizukuManager

/**
 * Управляет окнами оверлея: визуализация кнопок (не перехватывает касания), визуализатор касаний,
 * плавающая кнопка, быстрая панель, редактор раскладки.
 */
class OverlayController(private val ctx: Context) {
    private val wm: WindowManager = ctx.getSystemService(WindowManager::class.java)
    private val st = Settings.get(ctx)
    private val store = JsonStore.get(ctx)
    private val main = Handler(Looper.getMainLooper())

    var pkg = ""
        private set
    var preset: Preset? = null
        private set
    var manualCut = -1

    private var buttons: ButtonsOverlayView? = null
    private var buttonsLp: WindowManager.LayoutParams? = null
    private var viz: TouchVisualizer? = null
    private var vizLp: WindowManager.LayoutParams? = null
    private var floating: FloatingButton? = null
    private var panel: QuickPanel? = null
    private var editor: LayoutEditorView? = null
    private var editorLp: WindowManager.LayoutParams? = null
    private var lastMask = 0L
    private var lastRot = -1
    private var statsText = ""
    private var visible = false

    private fun canDraw(): Boolean = android.provider.Settings.canDrawOverlays(ctx)

    private fun dp(v: Float) = DisplayUtil.dp(ctx, v)

    // ---------------- жизненный цикл ----------------

    fun onRule(p: String) {
        if (p.isEmpty()) {
            hideAll()
            pkg = ""; preset = null; manualCut = -1
            return
        }
        if (p == ctx.packageName) {
            // VertiPlay сам в фокусе (опция «применять разрешение к самому VertiPlay»): экран уже уменьшен, оверлеев игры нет
            hideAll()
            pkg = ""; preset = null; manualCut = -1
            return
        }
        pkg = p
        manualCut = -1
        if (st.lastGamePkg != p) {
            st.lastGamePkg = p
            if (st.applySelfResolution) ProfileSync.pushAll(ctx)
        }
        reloadPreset()
        showAll()
    }

    fun reloadPreset() {
        if (pkg.isEmpty()) return
        val rot = DisplayUtil.rotation(ctx)
        val old = preset?.id
        preset = store.activePreset(store.profile(pkg), rot)
        lastRot = rot
        applyStyle()
        buttons?.layout = visibleLayout(rot)
        buttons?.refresh()
        if (old != null && old != preset?.id && st.sound) beep()
    }

    /** Экранные кнопки рисуются только если в пресете включён маппер. */
    private fun visibleLayout(rot: Int) = preset?.takeIf { it.mapperEnabled }?.layoutFor(rot)

    private fun beep() {
        try {
            android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 60)
                .startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 80)
        } catch (_: Throwable) { }
    }

    private fun applyStyle() {
        val b = buttons ?: return
        val p = preset
        b.visMode = p?.visMode ?: st.visMode
        b.alphaPct = p?.alpha ?: st.visAlpha
        b.strokeDp = st.strokeDp
        b.labelSp = st.labelSp
        b.strokeColor = st.strokeColor
        b.fillColor = st.fillColor
        b.allHidden = st.allHidden
    }

    private fun fullLp(keepAwake: Boolean, touchable: Boolean): WindowManager.LayoutParams {
        val sz = DisplayUtil.size(ctx)
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (keepAwake) flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val lp = WindowManager.LayoutParams(
            sz[0], sz[1], 0, 0, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.title = "VertiPlay"
        return lp
    }

    fun showAll() {
        if (!canDraw()) {
            Logger.w("overlay", "нет разрешения SYSTEM_ALERT_WINDOW")
            return
        }
        visible = true
        try {
            if (buttons == null) {
                val v = ButtonsOverlayView(ctx)
                val lp = fullLp(preset?.keepAwake ?: st.keepAwake, false)
                buttons = v; buttonsLp = lp
                applyStyle()
                v.layout = visibleLayout(DisplayUtil.rotation(ctx))
                wm.addView(v, lp)
            }
            if (viz == null && st.touchViz) {
                val v = TouchVisualizer(ctx)
                val lp = fullLp(false, false)
                viz = v; vizLp = lp
                wm.addView(v, lp)
            }
            if (floating == null && st.floatingEnabled && System.currentTimeMillis() >= st.floatHiddenUntil) addFloating()
        } catch (e: Throwable) {
            Logger.e("overlay", "showAll: ${e.message}")
        }
        ShizukuManager.async { it.setVisualizer(true) }
    }

    /** Пересоздать окна (после изменения настроек плавающей кнопки/визуализатора). */
    fun refreshWindows() {
        if (pkg.isEmpty()) return
        hideAll()
        reloadPreset()
        showAll()
    }

    fun hideAll() {
        visible = false
        panel?.hide()
        stopEditor()
        floating?.let { it.release(); try { wm.removeView(it) } catch (_: Throwable) { } }
        floating = null
        buttons?.let { try { wm.removeView(it) } catch (_: Throwable) { } }
        buttons = null
        viz?.let { try { wm.removeView(it) } catch (_: Throwable) { } }
        viz = null
        ShizukuManager.async { it.setVisualizer(false) }
    }

    fun destroy() {
        hideAll()
        panel = null
    }

    // ---------------- плавающая кнопка ----------------

    private fun addFloating() {
        val style = st.floatStyle.coerceIn(0, 2)
        val size = dp(st.floatSizeDp.toFloat())
        // боковая вкладка: узкая «пилюля» вдоль края экрана
        val winW = if (style == 0) size else (size * 0.55f).toInt().coerceAtLeast(dp(18f))
        val winH = if (style == 0) size else (size * 1.5f).toInt()
        val sz = DisplayUtil.size(ctx)
        val land = DisplayUtil.rotation(ctx) % 2 == 1
        val lp = WindowManager.LayoutParams(
            winW, winH, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.title = "VertiPlayFloat"
        val saved = preset?.let { st.floatPos(it.id, land) }
        val inset = dp(st.edgeInsetDp.toFloat())
        if (saved != null) {
            lp.x = (saved[0] * sz[0]).toInt().coerceIn(0, (sz[0] - winW).coerceAtLeast(0))
            lp.y = (saved[1] * sz[1]).toInt().coerceIn(0, (sz[1] - winH).coerceAtLeast(0))
        } else {
            lp.x = sz[0] - winW - inset
            lp.y = (sz[1] * 0.3f).toInt()
        }
        if (style != 0) lp.x = if (style == 1) 0 else (sz[0] - winW).coerceAtLeast(0)
        val f = FloatingButton(ctx, wm, lp, object : FloatingButton.Listener {
            override fun onTap() { togglePanel() }
            override fun onDoubleTap() {
                Actions.togglePause(ctx)
                updateFloating()
            }
            override fun onLongPress() {
                st.floatHiddenUntil = System.currentTimeMillis() + 5 * 60_000L
                Toast.makeText(ctx, R.string.float_hidden_5, Toast.LENGTH_SHORT).show()
                floating?.let { it.release(); try { wm.removeView(it) } catch (_: Throwable) { } }
                floating = null
                main.postDelayed({ if (visible && floating == null && st.floatingEnabled) showAll() }, 5 * 60_000L + 500L)
            }
            override fun onMoved(x: Int, y: Int) {
                val p = preset ?: return
                val s2 = DisplayUtil.size(ctx)
                st.setFloatPos(p.id, DisplayUtil.rotation(ctx) % 2 == 1, x.toFloat() / s2[0], y.toFloat() / s2[1])
            }
        })
        f.idleAlpha = st.floatAlpha.coerceIn(10, 100) / 100f
        f.alpha = f.idleAlpha
        f.screenW = sz[0]; f.screenH = sz[1]
        f.edgeInset = inset
        f.tabStyle = style
        f.paused = st.paused
        floating = f
        wm.addView(f, lp)
    }

    fun updateFloating() {
        floating?.paused = st.paused
    }

    // ---------------- панель ----------------

    private fun appLabel(): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg }

    private fun togglePanel() {
        val p = panel ?: QuickPanel(ctx, wm, this).also { panel = it }
        if (p.isShown) p.hide() else p.show(preset, appLabel())
    }

    /** Показать быструю панель для проверки положения (кнопка в настройках). */
    fun previewPanel() {
        if (!canDraw()) return
        val p = panel ?: QuickPanel(ctx, wm, this).also { panel = it }
        if (!p.isShown) p.show(preset, ctx.getString(R.string.app_name))
    }

    fun refreshButtons() {
        applyStyle()
        buttons?.refresh()
    }

    fun showZones(ms: Long) {
        buttons?.showZones(ms)
    }

    fun onScreenReset() {
        manualCut = -1
    }

    // ---------------- события из сервиса ----------------

    fun onActive(mask: Long) {
        buttons?.setMask(mask)
        val p = preset
        if ((p?.haptics ?: st.haptics) && (mask and lastMask.inv()) != 0L) vibrate()
        lastMask = mask
    }

    private fun vibrate() {
        try {
            ctx.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(12, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Throwable) { }
    }

    fun onDirections(data: FloatArray) {
        buttons?.setDirections(data)
    }

    fun onPointers(data: FloatArray) {
        viz?.setPointers(data)
    }

    fun onStats(s: ShizukuManager.Stats) {
        statsText = "p95 %.2f ms · p99 %.2f ms · touches %d\npad %s · shizuku %s".format(
            s.p95 / 1000f, s.p99 / 1000f, s.active,
            if (ShizukuManager.gamepadConnected) "●" else "○",
            if (ShizukuManager.isConnected) "●" else "○"
        )
        panel?.updateIndicator(statsText)
    }

    /** Смена размера/поворота: пересчёт окон. */
    fun onDisplayChanged() {
        if (!visible) return
        val sz = DisplayUtil.size(ctx)
        val rot = DisplayUtil.rotation(ctx)
        panel?.hide()
        buttons?.let { v -> buttonsLp?.let { it.width = sz[0]; it.height = sz[1]; try { wm.updateViewLayout(v, it) } catch (_: Throwable) { } } }
        viz?.let { v -> vizLp?.let { it.width = sz[0]; it.height = sz[1]; try { wm.updateViewLayout(v, it) } catch (_: Throwable) { } } }
        editor?.let { v -> editorLp?.let { it.width = sz[0]; it.height = sz[1]; try { wm.updateViewLayout(v, it) } catch (_: Throwable) { } } }
        floating?.let { f ->
            f.screenW = sz[0]; f.screenH = sz[1]
            val p = preset
            val saved = p?.let { st.floatPos(it.id, rot % 2 == 1) }
            if (saved != null) {
                f.lp.x = (saved[0] * sz[0]).toInt().coerceIn(0, (sz[0] - f.lp.width).coerceAtLeast(0))
                f.lp.y = (saved[1] * sz[1]).toInt().coerceIn(0, (sz[1] - f.lp.height).coerceAtLeast(0))
            } else {
                f.lp.x = f.lp.x.coerceIn(0, (sz[0] - f.lp.width).coerceAtLeast(0))
                f.lp.y = f.lp.y.coerceIn(0, (sz[1] - f.lp.height).coerceAtLeast(0))
            }
            if (f.tabStyle != 0) f.lp.x = f.tabX()
            try { wm.updateViewLayout(f, f.lp) } catch (_: Throwable) { }
        }
        if (rot != lastRot) reloadPreset()
    }

    // ---------------- редактор ----------------

    fun startEditor(clean: Boolean = false) {
        if (editor != null || !canDraw()) return
        val p = preset ?: return
        val rot = DisplayUtil.rotation(ctx)
        panel?.hide()
        ShizukuManager.async { it.setMapperPaused(true) } // на время правки геймпад не жмёт кнопки
        buttons?.visibility = View.GONE
        floating?.visibility = View.GONE
        val e = LayoutEditorView(ctx, this, p, rot)
        e.canvas.strokeColor = st.strokeColor
        e.canvas.fillColor = st.fillColor
        e.canvas.strokeDp = st.strokeDp
        e.canvas.labelSp = st.labelSp
        e.canvas.alphaPct = 90
        val lp = fullLp(false, true)
        editor = e; editorLp = lp
        try {
            wm.addView(e, lp)
            if (clean) e.startClean()
        } catch (t: Throwable) { Logger.e("overlay", "editor: ${t.message}"); editor = null }
    }

    fun stopEditor() {
        val e = editor ?: return
        e.release()
        try { wm.removeView(e) } catch (_: Throwable) { }
        editor = null
        editorLp = null
        buttons?.visibility = View.VISIBLE
        floating?.visibility = View.VISIBLE
        val paused = st.paused
        ShizukuManager.async { it.setMapperPaused(paused) }
        reloadPreset()
        ProfileSync.pushAll(ctx)
    }

    fun setEditorTouchable(t: Boolean) {
        val e = editor ?: return
        val lp = editorLp ?: return
        lp.flags = if (t) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(e, lp) } catch (_: Throwable) { }
    }
}
