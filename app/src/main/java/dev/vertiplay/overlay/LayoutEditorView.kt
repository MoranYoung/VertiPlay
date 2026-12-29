package dev.vertiplay.overlay

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import dev.vertiplay.R
import dev.vertiplay.data.BindType
import dev.vertiplay.data.Binding
import dev.vertiplay.data.JsonStore
import dev.vertiplay.data.Layout
import dev.vertiplay.data.Preset
import dev.vertiplay.mapper.BindingFactory
import dev.vertiplay.mapper.Capture
import dev.vertiplay.mapper.Codes
import dev.vertiplay.mapper.LiveInput
import dev.vertiplay.service.DisplayUtil
import dev.vertiplay.service.ProfileSync
import dev.vertiplay.shizuku.ShizukuManager
import java.util.ArrayDeque
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Режим правки раскладки (раздел 6.4): прозрачный оверлей поверх игры.
 * Перетаскивание, изменение радиуса (маркер/кнопки), сетка, дублирование, удаление,
 * «Назначить кнопку», пробное нажатие, undo/redo (50+ шагов), автосохранение.
 */
class LayoutEditorView(
    private val ctx: Context,
    private val ctl: OverlayController,
    private val preset: Preset,
    private val rotation: Int
) : FrameLayout(ctx) {

    val canvas = ButtonsOverlayView(ctx)
    private val themed = ContextThemeWrapper(ctx, R.style.Theme_VertiPlay_Overlay)
    private val store = JsonStore.get(ctx)
    private val dens = ctx.resources.displayMetrics.density
    private val layout: Layout
    private val undo = ArrayDeque<String>()
    private val redo = ArrayDeque<String>()
    private var sel: Binding? = null
    private val live = LiveInput()
    private val preview = object : ShizukuManager.Listener {
        override fun onRaw(data: IntArray) {
            live.feed(data)
            renderLive()
        }
    }
    private var mode = 0
    private var sub = 0
    private var downSnap: String? = null
    private var changed = false
    private var listening = false
    private var listenBtn: MaterialButton? = null
    private val info = TextView(themed)
    private val typeRow = HorizontalScrollView(themed)
    private val saveRun = Runnable { flushSave() }

    init {
        layout = if (rotation % 2 == 1) {
            if (preset.landscape.items.isEmpty()) preset.landscape.restore(preset.portrait.snapshot())
            preset.landscape
        } else preset.portrait
        setBackgroundColor(0x44000000)
        canvas.editMode = true
        canvas.layout = layout
        addView(canvas, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        buildToolbar()
        ShizukuManager.addListener(preview)
        startListening()
        keepMonitor()
        updateInfo()
    }

    /** Монитор геймпада нужен всё время, пока открыт редактор (и при выключенном 🎮) — для живой визуализации. */
    private fun keepMonitor() {
        ShizukuManager.async { it.setMonitor(true, true) }
    }

    /** Показывает на кнопках то, что сейчас происходит на геймпаде (касания в игру не отправляются). */
    private fun renderLive() {
        var mask = 0L
        val data = ArrayList<Float>()
        for ((i, b) in layout.items.withIndex()) {
            if (i >= 64) break
            var active = false
            when (b.type) {
                BindType.STICK, BindType.CAMERA -> {
                    var x = live.axis(b.src)
                    var y = live.axis(b.src2)
                    if (b.invX) x = -x
                    if (b.invY) y = -y
                    if (hypot(x, y) > maxOf(b.dead, 0.08f)) {
                        data.add(i.toFloat()); data.add(x); data.add(y)
                        active = true
                    }
                }
                BindType.DPAD -> {
                    var bits = 0
                    val src = intArrayOf(b.src, b.src2, b.src3, b.src4)
                    val def = intArrayOf(Codes.HAT_UP, Codes.HAT_DOWN, Codes.HAT_LEFT, Codes.HAT_RIGHT)
                    for (d in 0..3) if (live.isDown(if (src[d] == 0) def[d] else src[d])) bits = bits or (1 shl d)
                    if (bits != 0) {
                        data.add(i.toFloat()); data.add(bits.toFloat()); data.add(0f)
                    }
                }
                else -> active = live.isDown(b.src)
            }
            if (active) mask = mask or (1L shl i)
        }
        canvas.setMask(mask)
        canvas.setDirections(data.toFloatArray())
    }

    private fun mb(text: String, onClick: () -> Unit): MaterialButton {
        val b = MaterialButton(themed, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        b.text = text
        b.isAllCaps = false
        b.minWidth = 0
        b.minimumWidth = 0
        b.maxLines = 1
        // одинаковые отступы у всех кнопок панели — текст стоит на одной линии
        b.insetTop = 0
        b.insetBottom = 0
        b.setPadding((6 * dens).toInt(), 0, (6 * dens).toInt(), 0)
        b.setOnClickListener { onClick() }
        return b
    }

    private fun buildToolbar() {
        info.setTextColor(0xFFFFFFFF.toInt())
        info.setBackgroundColor(0xAA000000.toInt())
        info.setPadding((8 * dens).toInt(), (4 * dens).toInt(), (8 * dens).toInt(), (4 * dens).toInt())
        addView(info, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).also { it.topMargin = (40 * dens).toInt() })

        val row = LinearLayout(themed)
        row.orientation = LinearLayout.HORIZONTAL
        // (значок, действие, пояснение по долгому нажатию)
        val items: List<Triple<String, () -> Unit, Int>> = listOf(
            Triple("🎮", { toggleListen() }, R.string.ed_help_listen),
            Triple("+", { typeRow.visibility = if (typeRow.visibility == View.VISIBLE) View.GONE else View.VISIBLE }, R.string.ed_help_add),
            Triple("🔗", { learn() }, R.string.ed_help_learn),
            Triple("✥", { toggleDpadMode() }, R.string.ed_help_dpad),
            Triple("⧉", { duplicate() }, R.string.ed_help_dup),
            Triple("🗑", { delete() }, R.string.ed_help_del),
            Triple("🧹", { clearAll() }, R.string.ed_help_clear),
            Triple("R−", { resize(-0.01f) }, R.string.ed_help_rminus),
            Triple("R+", { resize(0.01f) }, R.string.ed_help_rplus),
            Triple("↶", { doUndo() }, R.string.ed_help_undo),
            Triple("↷", { doRedo() }, R.string.ed_help_redo),
            Triple("▦", { canvas.gridOn = !canvas.gridOn; canvas.refresh() }, R.string.ed_help_grid),
            Triple("▶", { test() }, R.string.ed_help_test),
            Triple("✓", { flushSave(); ctl.stopEditor() }, R.string.ed_help_done)
        )
        for ((t, a, help) in items) {
            val btn = mb(t, a)
            if (t == "🎮") listenBtn = btn
            // долгое нажатие — показать, что делает кнопка (в оверлее системные подсказки недоступны)
            btn.setOnLongClickListener { showHelp(help); true }
            row.addView(btn, LinearLayout.LayoutParams((52 * dens).toInt(), (52 * dens).toInt()).also { it.marginEnd = (4 * dens).toInt() })
        }
        val scroll = HorizontalScrollView(themed)
        scroll.setBackgroundColor(0xDD1A2129.toInt())
        scroll.isHorizontalScrollBarEnabled = false
        scroll.addView(row)
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).also { it.bottomMargin = (28 * dens).toInt() })

        val types = LinearLayout(themed)
        types.orientation = LinearLayout.HORIZONTAL
        for (t in BindType.entries) {
            types.addView(
                mb(t.name) { addBinding(t); typeRow.visibility = View.GONE },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (52 * dens).toInt()).also { it.marginEnd = (4 * dens).toInt() }
            )
        }
        typeRow.addView(types)
        typeRow.setBackgroundColor(0xDD1A2129.toInt())
        typeRow.visibility = View.GONE
        addView(typeRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).also { it.bottomMargin = (28 * dens + 52 * dens).toInt() })
    }

    // ---------------- действия ----------------

    private val helpRun = Runnable { updateInfo() }

    private fun showHelp(res: Int) {
        info.text = ctx.getString(res)
        removeCallbacks(helpRun)
        postDelayed(helpRun, 6000)
    }

    /** D-pad: переключение между «кнопки» (каждое направление — свой палец) и «джойстик» (один палец, диагонали). */
    private fun toggleDpadMode() {
        val s = sel
        if (s == null || s.type != BindType.DPAD) {
            Toast.makeText(ctx, R.string.ed_dpad_select, Toast.LENGTH_SHORT).show()
            return
        }
        pushUndo(layout.snapshot())
        s.dpadMode = if (s.dpadMode == 1) 0 else 1
        Toast.makeText(ctx, if (s.dpadMode == 1) R.string.ed_dpad_stick else R.string.ed_dpad_buttons, Toast.LENGTH_SHORT).show()
        updateInfo(); scheduleSave()
    }

    private fun pushUndo(snap: String) {
        undo.addLast(snap)
        while (undo.size > 80) undo.removeFirst()
        redo.clear()
    }

    private fun scheduleSave() {
        removeCallbacks(saveRun)
        postDelayed(saveRun, 600)
    }

    private fun flushSave() {
        removeCallbacks(saveRun)
        store.save(preset)
        ProfileSync.pushAll(ctx)
    }

    private fun updateInfo() {
        val b = sel
        info.text = if (b == null) ctx.getString(if (listening) R.string.editor_listen_hint else R.string.editor_hint)
        else "#${b.id} ${b.type.name}  ${Codes.label(b.src)}  r=${"%.3f".format(b.r)}" +
            (if (b.type == BindType.DPAD) (if (b.dpadMode == 1) "  ✥ 1 палец" else "  ✥ кнопки") else "")
        canvas.selectedId = b?.id ?: -1
        canvas.refresh()
    }

    private fun addBinding(t: BindType) {
        pushUndo(layout.snapshot())
        val b = Binding(layout.nextId(), t)
        b.label = if (t == BindType.STICK) "L" else if (t == BindType.CAMERA) "R" else ""
        if (t == BindType.STICK) b.r = 0.14f
        if (t == BindType.CAMERA) b.r = 0.2f
        if (t == BindType.CAMERA) b.dead = 0.1f
        layout.items.add(b)
        sel = b
        updateInfo(); scheduleSave()
    }

    private fun duplicate() {
        val s = sel ?: return
        pushUndo(layout.snapshot())
        val c = Binding.fromJson(s.toJson())
        c.id = layout.nextId()
        c.x = (c.x + 0.04f).coerceAtMost(1f); c.y = (c.y + 0.04f).coerceAtMost(1f)
        c.src = 0
        layout.items.add(c)
        sel = c
        updateInfo(); scheduleSave()
    }

    private fun delete() {
        val s = sel ?: return
        pushUndo(layout.snapshot())
        layout.items.remove(s)
        sel = null
        updateInfo(); scheduleSave()
    }

    private fun resize(d: Float) {
        val s = sel ?: return
        pushUndo(layout.snapshot())
        s.r = (s.r + d).coerceIn(0.02f, 0.5f)
        updateInfo(); scheduleSave()
    }

    private fun doUndo() {
        if (undo.isEmpty()) return
        redo.addLast(layout.snapshot())
        layout.restore(undo.removeLast())
        sel = null
        updateInfo(); scheduleSave()
    }

    private fun doRedo() {
        if (redo.isEmpty()) return
        undo.addLast(layout.snapshot())
        layout.restore(redo.removeLast())
        sel = null
        updateInfo(); scheduleSave()
    }

    private fun learn() {
        val s = sel ?: return
        Toast.makeText(ctx, R.string.press_gamepad_button, Toast.LENGTH_SHORT).show()
        Capture.start { res ->
            post { keepMonitor() }
            if (res == null) { Toast.makeText(ctx, R.string.capture_timeout, Toast.LENGTH_SHORT).show(); if (listening) startListening(); return@start }
            pushUndo(layout.snapshot())
            when (s.type) {
                BindType.STICK, BindType.CAMERA -> { s.src = res.stickX; s.src2 = res.stickY }
                BindType.DPAD -> {
                    if (res.button in Codes.HAT_UP..Codes.HAT_RIGHT) {
                        s.src = Codes.HAT_UP; s.src2 = Codes.HAT_DOWN; s.src3 = Codes.HAT_LEFT; s.src4 = Codes.HAT_RIGHT
                    } else if (s.src == 0) s.src = res.button
                    else if (s.src2 == 0) s.src2 = res.button
                    else if (s.src3 == 0) s.src3 = res.button
                    else s.src4 = res.button
                }
                else -> s.src = res.button
            }
            if (s.label.isEmpty()) s.label = Codes.label(s.src).take(4)
            updateInfo(); scheduleSave()
            if (listening) startListening()
        }
    }

    // ---------------- «нажал кнопку на геймпаде → она появилась на экране» ----------------

    private fun startListening() {
        listening = Capture.startContinuous { res -> onPadInput(res) }
        if (!listening) Toast.makeText(ctx, R.string.editor_no_pad, Toast.LENGTH_LONG).show()
        listenBtn?.alpha = if (listening) 1f else 0.5f
        updateInfo()
    }

    private fun toggleListen() {
        if (listening) {
            Capture.cancel()
            keepMonitor()
            listening = false
            listenBtn?.alpha = 0.5f
            Toast.makeText(ctx, R.string.editor_listen_off, Toast.LENGTH_SHORT).show()
            updateInfo()
        } else {
            startListening()
            if (listening) Toast.makeText(ctx, R.string.editor_listen_on, Toast.LENGTH_SHORT).show()
        }
    }

    /** Нажатие на геймпаде: если такой источник уже привязан — выделяем его, иначе создаём новую кнопку. */
    private fun onPadInput(res: Capture.Result) {
        val existing = BindingFactory.find(layout, res)
        if (existing.isNotEmpty()) {
            if (sel !== existing[0]) { sel = existing[0]; updateInfo() }
            return
        }
        pushUndo(layout.snapshot())
        val nb = BindingFactory.create(res, layout.nextId(), layout.items.size)
        layout.items.add(nb)
        sel = nb
        Toast.makeText(ctx, ctx.getString(R.string.editor_added, Codes.label(res.button)), Toast.LENGTH_SHORT).show()
        updateInfo(); scheduleSave()
    }

    private fun clearAll() {
        if (layout.items.isEmpty()) return
        pushUndo(layout.snapshot())
        layout.items.clear()
        sel = null
        updateInfo(); scheduleSave()
    }

    /** Вызывается снаружи (диалог «чистый экран»). */
    fun startClean() {
        if (layout.items.isNotEmpty()) clearAll()
    }

    /** Пробное нажатие: на время инжекции окно редактора становится «прозрачным» для касаний. */
    private fun test() {
        val s = sel ?: return
        ctl.setEditorTouchable(false)
        ShizukuManager.async { it.injectTap(s.x, s.y, 150) }
        postDelayed({ ctl.setEditorTouchable(true) }, 450)
    }

    // ---------------- касания ----------------

    private fun snap(v: Float): Float {
        val x = v.coerceIn(0f, 1f)
        return if (canvas.gridOn) (x * ButtonsOverlayView.GRID).roundToInt().toFloat() / ButtonsOverlayView.GRID else x
    }

    private fun hit(px: Float, py: Float): Boolean {
        val w = width.toFloat()
        val h = height.toFloat()
        val s = min(w, h)
        val slop = 28 * dens
        val cur = sel
        if (cur != null && cur.type != BindType.DPAD && cur.type != BindType.SWIPE) {
            if (hypot(px - (cur.x * w + cur.r * s), py - cur.y * h) < slop) { mode = 2; return true }
        }
        for (i in layout.items.indices.reversed()) {
            val b = layout.items[i]
            when (b.type) {
                BindType.DPAD -> for (d in 0..3) {
                    if (hypot(px - b.dpad[d * 2] * w, py - b.dpad[d * 2 + 1] * h) < maxOf(0.05f * s, slop)) {
                        sel = b; mode = 3; sub = d; return true
                    }
                }
                BindType.SWIPE -> {
                    if (hypot(px - b.x2 * w, py - b.y2 * h) < slop) { sel = b; mode = 4; return true }
                    if (hypot(px - b.x * w, py - b.y * h) < slop) { sel = b; mode = 1; return true }
                }
                else -> if (hypot(px - b.x * w, py - b.y * h) < maxOf(b.r * s, slop)) { sel = b; mode = 1; return true }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val w = width.toFloat()
        val h = height.toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                typeRow.visibility = View.GONE
                downSnap = layout.snapshot()
                changed = false
                mode = 0
                if (!hit(e.x, e.y)) sel = null
                updateInfo()
            }
            MotionEvent.ACTION_MOVE -> {
                val b = sel ?: return true
                when (mode) {
                    1 -> { b.x = snap(e.x / w); b.y = snap(e.y / h); changed = true }
                    2 -> {
                        b.r = (hypot(e.x - b.x * w, e.y - b.y * h) / min(w, h)).coerceIn(0.02f, 0.5f); changed = true
                    }
                    3 -> { b.dpad[sub * 2] = snap(e.x / w); b.dpad[sub * 2 + 1] = snap(e.y / h); changed = true }
                    4 -> { b.x2 = snap(e.x / w); b.y2 = snap(e.y / h); changed = true }
                }
                if (changed) canvas.refresh()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (changed) {
                    downSnap?.let { pushUndo(it) }
                    scheduleSave()
                    updateInfo()
                }
                mode = 0
            }
        }
        return true
    }

    fun release() {
        removeCallbacks(saveRun)
        removeCallbacks(helpRun)
        ShizukuManager.removeListener(preview)
        Capture.cancel()
        ShizukuManager.async { it.setMonitor(false, false) }
    }
}
