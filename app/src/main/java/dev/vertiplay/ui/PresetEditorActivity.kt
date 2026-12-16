package dev.vertiplay.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.vertiplay.R
import dev.vertiplay.data.BindType
import dev.vertiplay.data.Binding
import dev.vertiplay.data.JsonStore
import dev.vertiplay.data.Layout
import dev.vertiplay.data.Preset
import dev.vertiplay.data.Special
import dev.vertiplay.databinding.ActivityPresetEditorBinding
import dev.vertiplay.databinding.DialogBindingBinding
import dev.vertiplay.databinding.ItemBindingBinding
import dev.vertiplay.mapper.Capture
import dev.vertiplay.overlay.CutPreviewOverlay
import dev.vertiplay.mapper.Codes
import dev.vertiplay.service.DisplayUtil
import dev.vertiplay.service.ProfileSync
import dev.vertiplay.service.VertiPlayService
import dev.vertiplay.shizuku.ShizukuManager
import dev.vertiplay.ui.Ui.float
import dev.vertiplay.ui.Ui.int
import org.json.JSONObject

/** Редактор пресета: экран (обрезка), видимость, авто-действия, список привязок. */
class PresetEditorActivity : AppCompatActivity() {
    private lateinit var b: ActivityPresetEditorBinding
    private lateinit var store: JsonStore
    private lateinit var p: Preset
    private val main = Handler(Looper.getMainLooper())
    private var physH = 2400
    private var land = false
    private var unit = 1
    private var loading = true
    private val adapter = Adapter()
    private var preview: CutPreviewOverlay? = null
    private val saveRun = Runnable { store.save(p); ProfileSync.pushAll(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityPresetEditorBinding.inflate(layoutInflater)
        setContentView(b.root)
        store = JsonStore.get(this)
        p = store.preset(intent.getStringExtra(EXTRA_ID) ?: "") ?: run { finish(); return }
        val sz = DisplayUtil.size(this)
        physH = maxOf(sz[0], sz[1])
        ShizukuManager.async { s ->
            try {
                val ph = JSONObject(s.displayInfo).optInt("physH", 0)
                if (ph > 0) main.post { physH = ph; setupCutRange() }
            } catch (_: Throwable) { }
        }
        bindUi()
        loading = false
    }

    override fun onDestroy() {
        preview?.dismiss()
        preview = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // Раскладку могли изменить в экранном редакторе (оверлей) — подтягиваем свежую версию,
        // иначе следующий onPause перезапишет правки устаревшими данными.
        if (!::p.isInitialized || !::store.isInitialized) return
        val fresh = store.preset(p.id) ?: return
        p.portrait.restore(fresh.portrait.snapshot())
        p.landscape.restore(fresh.landscape.snapshot())
        if (!loading) try { adapter.notifyDataSetChanged() } catch (_: Throwable) { }
    }

    override fun onPause() {
        main.removeCallbacks(saveRun)
        store.save(p)
        ProfileSync.pushAll(this)
        super.onPause()
    }

    private fun changed() {
        if (loading) return
        main.removeCallbacks(saveRun)
        main.postDelayed(saveRun, 500)
    }

    private fun setupCutRange() {
        b.sbCut.max = physH / 2
        b.sbCut.progress = p.cutPx.coerceIn(0, physH / 2)
        showCut()
    }

    private fun showCut() {
        val ydpi = DisplayUtil.metrics(this).ydpi
        val mm = p.cutPx / ydpi * 25.4f
        val pct = p.cutPx * 100f / physH
        val s = when (unit) {
            0 -> "${p.cutPx} px  (${Ui.fmt(pct, 1)} %, ${Ui.fmt(mm, 1)} mm)"
            2 -> "${Ui.fmt(mm, 1)} mm  (${p.cutPx} px, ${Ui.fmt(pct, 1)} %)"
            else -> "${Ui.fmt(pct, 1)} %  (${p.cutPx} px, ${Ui.fmt(mm, 1)} mm)"
        }
        b.tvCut.text = getString(R.string.cut_label, s, physH - p.cutPx)
    }

    private fun setCut(v: Int) {
        p.cutPx = v.coerceIn(0, physH / 2)
        if (b.sbCut.progress != p.cutPx) b.sbCut.progress = p.cutPx
        showCut(); changed()
    }

    private fun bindUi() {
        b.etName.setText(p.name)
        b.etName.setOnFocusChangeListener { _, f -> if (!f) { p.name = b.etName.text.toString().ifBlank { p.name }; changed() } }

        // Секции «Экран» и «Маппер» включаются независимо; настройки видны только у включённой секции
        b.swScreenEnabled.isChecked = p.screenEnabled
        b.swMapperEnabled.isChecked = p.mapperEnabled
        showSections()
        b.swScreenEnabled.setOnCheckedChangeListener { _, on ->
            p.screenEnabled = on
            if (on && p.cutPx <= 0) setCut((physH * dev.vertiplay.data.Templates.DEFAULT_CUT_FRACTION).toInt())
            showSections(); changed()
        }
        b.swMapperEnabled.setOnCheckedChangeListener { _, on ->
            p.mapperEnabled = on
            showSections(); changed()
        }

        Ui.spinner(this, b.spinOrientation, Ui.arr(this, R.array.orientation_entries), p.orientation) { p.orientation = it; changed() }
        Ui.spinner(this, b.spinUnits, Ui.arr(this, R.array.units_entries), unit) { unit = it; showCut() }
        b.sbCut.max = physH / 2
        b.sbCut.progress = p.cutPx.coerceIn(0, physH / 2)
        b.sbCut.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) { if (fromUser) setCut(v) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        showCut()
        b.btnCutMinus.setOnClickListener { setCut(p.cutPx - 1) }
        b.btnCutPlus.setOnClickListener { setCut(p.cutPx + 1) }
        b.swLandCut.isChecked = p.landscapeCut
        b.swLandCut.setOnCheckedChangeListener { _, on -> p.landscapeCut = on; changed() }
        b.swComp.isChecked = p.compDensity
        b.swComp.setOnCheckedChangeListener { _, on -> p.compDensity = on; changed() }
        b.btnApplyTest.setOnClickListener { testApply() }
        b.btnPreviewCut.setOnClickListener { previewCut() }
        b.btnVertical.setOnClickListener {
            startActivity(Intent(this, VerticalWizardActivity::class.java).putExtra(PresetEditorActivity.EXTRA_ID, p.id))
        }

        Ui.spinner(this, b.spinVis, Ui.arr(this, R.array.vis_entries), (p.visMode ?: -1) + 1) { p.visMode = if (it == 0) null else it - 1; changed() }
        b.cbAlphaInherit.isChecked = p.alpha == null
        b.sbAlpha.progress = p.alpha ?: 60
        b.sbAlpha.isEnabled = p.alpha != null
        b.cbAlphaInherit.setOnCheckedChangeListener { _, on ->
            b.sbAlpha.isEnabled = !on
            p.alpha = if (on) null else b.sbAlpha.progress
            changed()
        }
        b.sbAlpha.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) { if (fromUser && !b.cbAlphaInherit.isChecked) { p.alpha = v; changed() } }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        val tri = Ui.arr(this, R.array.tri_entries)
        fun triIdx(v: Boolean?) = if (v == null) 0 else if (v) 1 else 2
        fun triVal(i: Int): Boolean? = if (i == 0) null else i == 1
        Ui.spinner(this, b.spinDnd, tri, triIdx(p.dnd)) { p.dnd = triVal(it); changed() }
        Ui.spinner(this, b.spinAwake, tri, triIdx(p.keepAwake)) { p.keepAwake = triVal(it); changed() }
        Ui.spinner(this, b.spinHaptics, tri, triIdx(p.haptics)) { p.haptics = triVal(it); changed() }
        b.swJitter.isChecked = p.jitter
        b.swJitter.setOnCheckedChangeListener { _, on -> p.jitter = on; changed() }
        showDevice()
        b.btnDevice.setOnClickListener { pickDevice() }

        b.tabs.check(R.id.tab_portrait)
        b.tabs.addOnButtonCheckedListener { _, id, checked ->
            if (checked) { land = id == R.id.tab_landscape; adapter.notifyDataSetChanged() }
        }
        b.rvBindings.layoutManager = LinearLayoutManager(this)
        b.rvBindings.adapter = adapter
        b.btnAddBinding.setOnClickListener { editBinding(null) }
        b.btnCopyLayout.setOnClickListener {
            val from = if (land) p.portrait else p.landscape
            val to = if (land) p.landscape else p.portrait
            AlertDialog.Builder(this).setMessage(R.string.pe_copy_q)
                .setPositiveButton(android.R.string.ok) { _, _ -> to.restore(from.snapshot()); adapter.notifyDataSetChanged(); changed() }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
        b.btnEditOverlay.setOnClickListener { editOnScreen() }
    }

    private fun showSections() {
        b.boxScreen.visibility = if (p.screenEnabled) View.VISIBLE else View.GONE
        b.tvScreenOff.visibility = if (p.screenEnabled) View.GONE else View.VISIBLE
        b.boxMapper.visibility = if (p.mapperEnabled) View.VISIBLE else View.GONE
        b.tvMapperOff.visibility = if (p.mapperEnabled) View.GONE else View.VISIBLE
    }

    /**
     * Предпросмотр обрезки: поверх экрана появляется ползунок (сверху), который заливает чёрным нижнюю часть
     * экрана. Разрешение не меняется — можно надеть геймпад и подогнать линию к его верхнему краю.
     */
    private fun previewCut() {
        if (!android.provider.Settings.canDrawOverlays(this)) { Ui.overlaySettings(this); return }
        preview?.dismiss()
        val ov = CutPreviewOverlay(applicationContext, physH / 2, physH, p.cutPx) { applied, cut ->
            preview = null
            if (applied) {
                setCut(cut)
                Ui.toast(this, getString(R.string.preview_applied, cut))
            }
        }
        if (ov.show()) preview = ov else Ui.toast(this, R.string.preview_failed)
    }

    private fun showDevice() {
        b.tvDevice.text = getString(R.string.pe_device_fmt, p.gamepadName.ifEmpty { getString(R.string.auto_detect) })
    }

    private fun pickDevice() {
        val s = ShizukuManager.service
        if (s == null) { Ui.toast(this, R.string.need_service); return }
        ShizukuManager.io.execute {
            val arr = try { org.json.JSONArray(s.listInputDevices()) } catch (_: Throwable) { org.json.JSONArray() }
            main.post {
                val names = ArrayList<String>()
                val raw = ArrayList<String>()
                names.add(getString(R.string.auto_detect)); raw.add("")
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    names.add(o.optString("name")); raw.add(o.optString("name"))
                }
                AlertDialog.Builder(this).setTitle(R.string.pe_gamepad_profile).setItems(names.toTypedArray()) { _, w ->
                    p.gamepadName = raw[w]; showDevice(); changed()
                    val path = if (w == 0) "" else arr.getJSONObject(w - 1).optString("path")
                    ShizukuManager.async { it.setSelectedDevice(path) }
                }.show()
            }
        }
    }

    /** Пробное применение размера с откатом через 10 с (как у системного разрешения экрана). */
    private fun testApply() {
        val s = ShizukuManager.service
        if (s == null) { Ui.toast(this, R.string.need_service); return }
        val cut = p.cutPx
        val comp = p.compDensity
        ShizukuManager.io.execute { try { s.applyScreenCut(cut, comp) } catch (_: Throwable) { } }
        var left = 10
        val dlg = AlertDialog.Builder(this).setTitle(R.string.keep_size_title)
            .setMessage(getString(R.string.keep_size_q, left))
            .setPositiveButton(R.string.keep, null)
            .setNegativeButton(R.string.revert) { _, _ -> ShizukuManager.async { it.restoreScreen() } }
            .setCancelable(false).create()
        val tick = object : Runnable {
            override fun run() {
                if (!dlg.isShowing) return
                left--
                if (left <= 0) {
                    dlg.dismiss()
                    ShizukuManager.async { it.restoreScreen() }
                    return
                }
                dlg.setMessage(getString(R.string.keep_size_q, left))
                main.postDelayed(this, 1000)
            }
        }
        dlg.show()
        main.postDelayed(tick, 1000)
    }

    private fun editOnScreen() {
        if (!android.provider.Settings.canDrawOverlays(this)) { Ui.overlaySettings(this); return }
        store.save(p)
        ProfileSync.pushAll(this)
        AlertDialog.Builder(this)
            .setTitle(R.string.editor_clean_title)
            .setMessage(R.string.editor_clean_msg)
            .setPositiveButton(R.string.editor_clean_yes) { _, _ -> launchEditor(true) }
            .setNegativeButton(R.string.editor_clean_keep) { _, _ -> launchEditor(false) }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    /** Запускает игру с этим пресетом (если она ещё не открыта) и открывает редактор поверх неё. */
    private fun launchEditor(clean: Boolean) {
        val ov0 = VertiPlayService.instance?.overlay
        if (ov0 == null || ov0.pkg != p.pkg || ov0.preset?.id != p.id) {
            if (!GameLauncher.launch(this, p.pkg, p.id)) return
        } else {
            openGame(p.pkg)
        }
        waitForOverlay(0, clean)
    }

    private fun waitForOverlay(tries: Int, clean: Boolean) {
        val ov = VertiPlayService.instance?.overlay
        if (ov != null && ov.pkg == p.pkg && ov.preset != null) {
            // небольшая пауза: игра должна успеть появиться, а экран — примениться
            main.postDelayed({ ov.startEditor(clean) }, 900)
            return
        }
        if (tries >= 40) {
            AlertDialog.Builder(this).setMessage(R.string.pe_edit_need_game).setPositiveButton(android.R.string.ok, null).show()
            return
        }
        main.postDelayed({ waitForOverlay(tries + 1, clean) }, 400)
    }

    private fun openGame(pkg: String) {
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return
        startActivity(i)
    }

    private fun currentLayout(): Layout = if (land) p.landscape else p.portrait

    // ---------------- привязки ----------------

    private inner class Adapter : RecyclerView.Adapter<VH>() {
        override fun onCreateViewHolder(parent: ViewGroup, t: Int) = VH(ItemBindingBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        override fun getItemCount() = currentLayout().items.size
        override fun onBindViewHolder(h: VH, pos: Int) {
            val bd = currentLayout().items[pos]
            h.b.tvLabel.text = "#${bd.id} ${bd.type.name} ${bd.label}"
            h.b.tvInfo.text = "${Codes.label(bd.src)}  (${Ui.fmt(bd.x, 2)}; ${Ui.fmt(bd.y, 2)})"
            h.b.root.setOnClickListener { editBinding(bd) }
            h.b.btnDel.setOnClickListener {
                currentLayout().items.remove(bd); notifyDataSetChanged(); changed()
            }
        }
    }

    private class VH(val b: ItemBindingBinding) : RecyclerView.ViewHolder(b.root)

    private fun editBinding(existing: Binding?) {
        val d = DialogBindingBinding.inflate(layoutInflater)
        val bd = existing?.let { Binding.fromJson(it.toJson()) } ?: Binding(currentLayout().nextId(), BindType.HOLD)
        val types = BindType.entries
        val typeNames = Ui.arr(this, R.array.type_entries)
        val typeHints = Ui.arr(this, R.array.type_hints)

        fun showSrc() {
            d.tvSrc1.text = Codes.label(bd.src); d.tvSrc2.text = Codes.label(bd.src2)
            d.tvSrc3.text = Codes.label(bd.src3); d.tvSrc4.text = Codes.label(bd.src4)
        }

        fun layoutForType(t: BindType) {
            fun vis(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
            val stickLike = t == BindType.STICK || t == BindType.CAMERA
            d.tvTypeHint.text = typeHints[t.ordinal]
            vis(d.rowSrc2, stickLike || t == BindType.DPAD)
            vis(d.rowSrc3, t == BindType.DPAD)
            vis(d.rowSrc4, t == BindType.DPAD)
            d.tvSrc1Name.setText(if (stickLike) R.string.bd_axis_x else if (t == BindType.DPAD) R.string.bd_up else R.string.bd_source)
            d.tvSrc2Name.setText(if (stickLike) R.string.bd_axis_y else R.string.bd_down)
            d.tvSrc3Name.setText(R.string.bd_left)
            d.tvSrc4Name.setText(R.string.bd_right)
            vis(d.grpPos, t != BindType.DPAD && t != BindType.LAYER && t != BindType.SPECIAL)
            vis(d.grpPos2, t == BindType.SWIPE || t == BindType.TAP)
            vis(d.etDpad, t == BindType.DPAD)
            vis(d.cbDpadStick, t == BindType.DPAD)
            vis(d.etHz, t == BindType.TURBO)
            vis(d.grpStick, stickLike)
            vis(d.cbHold, t == BindType.STICK)
            vis(d.etThr, t == BindType.TRIGGER)
            vis(d.grpLayerTarget, t == BindType.LAYER)
            vis(d.grpSpecial, t == BindType.SPECIAL)
            vis(d.grpMacro, t == BindType.MACRO)
        }

        Ui.spinner(this, d.spinType, typeNames, bd.type.ordinal) { bd.type = types[it]; layoutForType(bd.type) }
        d.etLabel.setText(bd.label)
        d.etX.setText(Ui.fmt(bd.x)); d.etY.setText(Ui.fmt(bd.y)); d.etR.setText(Ui.fmt(bd.r))
        d.etX2.setText(Ui.fmt(bd.x2)); d.etY2.setText(Ui.fmt(bd.y2)); d.etDur.setText(bd.durMs.toString())
        d.etDpad.setText(bd.dpad.joinToString(", ") { Ui.fmt(it, 3) })
        d.etHz.setText(Ui.fmt(bd.hz, 1))
        d.etDead.setText(Ui.fmt(bd.dead, 2)); d.etSensx.setText(Ui.fmt(bd.sensX, 2)); d.etSensy.setText(Ui.fmt(bd.sensY, 2))
        d.etAccel.setText(Ui.fmt(bd.accel, 2)); d.etThr.setText(Ui.fmt(bd.threshold, 2))
        d.cbInvx.isChecked = bd.invX; d.cbInvy.isChecked = bd.invY; d.cbHold.isChecked = bd.hold; d.cbLoop.isChecked = bd.loop
        d.cbDpadStick.isChecked = bd.dpadMode == 1
        d.etMacro.setText(bd.macro)
        Ui.spinner(this, d.spinCurve, Ui.arr(this, R.array.curve_entries), bd.curve)
        Ui.spinner(this, d.spinLayerTarget, Ui.arr(this, R.array.layer_target_entries), bd.layerTarget)
        Ui.spinner(this, d.spinSpecial, Ui.arr(this, R.array.special_entries), Special.ALL.indexOf(bd.special).coerceAtLeast(0))
        Ui.spinner(this, d.spinLayer, Ui.arr(this, R.array.layer_entries), bd.layer + 1)
        Ui.spinner(this, d.spinBvis, Ui.arr(this, R.array.vis_entries), bd.vis + 1)
        showSrc()
        layoutForType(bd.type)

        fun capture(slot: Int) {
            Ui.toast(this, R.string.press_gamepad_button)
            Capture.start { r ->
                if (r == null) { Ui.toast(this, R.string.capture_timeout); return@start }
                val stickLike = bd.type == BindType.STICK || bd.type == BindType.CAMERA
                if (stickLike && slot == 1) { bd.src = r.stickX; bd.src2 = r.stickY }
                else if (stickLike && slot == 2) bd.src2 = if (r.button in Codes.AXIS_NEG until Codes.AXIS_NEG + Codes.MAX_ABS) r.button - 100 else r.button
                else when (slot) { 1 -> bd.src = r.button; 2 -> bd.src2 = r.button; 3 -> bd.src3 = r.button; else -> bd.src4 = r.button }
                showSrc()
            }
        }
        d.btnCap1.setOnClickListener { capture(1) }
        d.btnCap2.setOnClickListener { capture(2) }
        d.btnCap3.setOnClickListener { capture(3) }
        d.btnCap4.setOnClickListener { capture(4) }
        d.btnTest.setOnClickListener {
            val x = d.etX.float(bd.x); val y = d.etY.float(bd.y)
            ShizukuManager.async { it.injectTap(x, y, 150) }
        }

        AlertDialog.Builder(this).setTitle(R.string.pe_binding).setView(d.root)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                Capture.cancel()
                bd.label = d.etLabel.text.toString()
                bd.x = d.etX.float(bd.x).coerceIn(0f, 1f); bd.y = d.etY.float(bd.y).coerceIn(0f, 1f)
                bd.r = d.etR.float(bd.r).coerceIn(0.01f, 0.6f)
                bd.x2 = d.etX2.float(bd.x2).coerceIn(0f, 1f); bd.y2 = d.etY2.float(bd.y2).coerceIn(0f, 1f)
                bd.durMs = d.etDur.int(bd.durMs).coerceAtLeast(1)
                val pts = d.etDpad.text.toString().split(',').mapNotNull { it.trim().replace(',', '.').toFloatOrNull() }
                if (pts.size == 8) bd.dpad = pts.toFloatArray()
                bd.hz = d.etHz.float(bd.hz).coerceIn(1f, 30f)
                bd.dead = d.etDead.float(bd.dead).coerceIn(0f, 0.95f)
                bd.sensX = d.etSensx.float(bd.sensX); bd.sensY = d.etSensy.float(bd.sensY)
                bd.accel = d.etAccel.float(bd.accel); bd.threshold = d.etThr.float(bd.threshold).coerceIn(0.05f, 0.95f)
                bd.invX = d.cbInvx.isChecked; bd.invY = d.cbInvy.isChecked; bd.hold = d.cbHold.isChecked; bd.loop = d.cbLoop.isChecked
                bd.dpadMode = if (d.cbDpadStick.isChecked) 1 else 0
                bd.macro = d.etMacro.text.toString()
                bd.curve = d.spinCurve.selectedItemPosition
                bd.layerTarget = d.spinLayerTarget.selectedItemPosition
                bd.special = Special.ALL[d.spinSpecial.selectedItemPosition.coerceIn(0, Special.ALL.size - 1)]
                bd.layer = d.spinLayer.selectedItemPosition - 1
                bd.vis = d.spinBvis.selectedItemPosition - 1
                val l = currentLayout()
                if (existing == null) l.items.add(bd)
                else { val i = l.items.indexOf(existing); if (i >= 0) l.items[i] = bd }
                adapter.notifyDataSetChanged()
                changed()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> Capture.cancel() }
            .setOnCancelListener { Capture.cancel() }
            .show()
    }

    companion object {
        const val EXTRA_ID = "preset_id"
    }
}
