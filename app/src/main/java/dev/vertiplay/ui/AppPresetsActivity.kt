package dev.vertiplay.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.EditText
import android.widget.PopupMenu
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.vertiplay.R
import dev.vertiplay.data.JsonStore
import dev.vertiplay.data.Preset
import dev.vertiplay.data.Template
import dev.vertiplay.data.Templates
import dev.vertiplay.databinding.ActivityAppPresetsBinding
import dev.vertiplay.databinding.ItemPresetBinding
import dev.vertiplay.diag.Logger
import dev.vertiplay.service.DisplayUtil
import dev.vertiplay.service.ProfileSync
import org.json.JSONObject

/** Пресеты выбранного приложения: добавить из шаблона, активировать, дублировать, переименовать, экспорт/импорт. */
class AppPresetsActivity : AppCompatActivity() {
    private lateinit var b: ActivityAppPresetsBinding
    private lateinit var store: JsonStore
    private var pkg = ""
    private var list: List<Preset> = emptyList()
    private var pendingExport: Preset? = null
    private val adapter = Adapter()

    private val exportOne = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val p = pendingExport
        if (uri == null || p == null) return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(p.toJson().toString(1).toByteArray()) }
            Ui.toast(this, R.string.export_done)
        } catch (e: Exception) { Ui.toast(this, R.string.error_generic) }
    }

    private val exportAll = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri)?.use { store.exportPresetsZip(it, store.presets(pkg), false) }
            Ui.toast(this, R.string.export_done)
        } catch (e: Exception) { Ui.toast(this, R.string.error_generic) }
    }

    private val importer = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@registerForActivityResult
            var n = 0
            if (bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
                n = store.importZip(bytes.inputStream())
            } else {
                val p = Preset.fromJson(JSONObject(String(bytes)))
                p.pkg = pkg
                if (store.preset(p.id) != null) p.id = Preset.newId()
                store.save(p)
                n = 1
            }
            Ui.toast(this, getString(R.string.import_done, n))
            reload()
        } catch (e: Exception) {
            Logger.e("import", e.message ?: "")
            Ui.toast(this, R.string.error_generic)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAppPresetsBinding.inflate(layoutInflater)
        setContentView(b.root)
        store = JsonStore.get(this)
        pkg = intent.getStringExtra(EXTRA_PKG) ?: run { finish(); return }
        b.tvTitle.text = intent.getStringExtra(EXTRA_LABEL) ?: pkg
        b.tvPkg.text = pkg
        b.rvPresets.layoutManager = LinearLayoutManager(this)
        b.rvPresets.adapter = adapter
        b.swEnabled.isChecked = store.profile(pkg).enabled
        b.swEnabled.setOnCheckedChangeListener { _, on ->
            val ap = store.profile(pkg)
            ap.enabled = on
            store.saveProfile(ap)
            ProfileSync.pushAll(this)
        }
        b.btnLaunch.setOnClickListener {
            if (list.isEmpty()) { Ui.toast(this, R.string.launch_need_preset); return@setOnClickListener }
            GameLauncher.launch(this, pkg)
            b.swEnabled.isChecked = true
        }
        b.btnAdd.setOnClickListener { chooseTemplate() }
        b.btnImport.setOnClickListener { importer.launch(arrayOf("application/json", "application/zip", "application/octet-stream")) }
        b.btnExportAll.setOnClickListener { exportAll.launch("vertiplay-$pkg.zip") }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        list = store.presets(pkg)
        adapter.notifyDataSetChanged()
    }

    private fun chooseTemplate() {
        val ts = Template.entries
        val names = ts.map { getString(it.titleRes) }.toTypedArray()
        AlertDialog.Builder(this).setTitle(R.string.choose_template).setItems(names) { _, w ->
            val et = EditText(this)
            et.setText(names[w])
            AlertDialog.Builder(this).setTitle(R.string.preset_name).setView(et)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val sz = DisplayUtil.size(this)
                    val p = Templates.create(ts[w], pkg, et.text.toString().ifBlank { names[w] }, maxOf(sz[0], sz[1]))
                    store.save(p)
                    val ap = store.profile(pkg)
                    if (ap.activePresetId.isEmpty()) ap.activePresetId = p.id
                    store.saveProfile(ap)
                    ProfileSync.pushAll(this)
                    reload()
                    startActivity(Intent(this, PresetEditorActivity::class.java).putExtra(PresetEditorActivity.EXTRA_ID, p.id))
                }
                .setNegativeButton(android.R.string.cancel, null).show()
        }.show()
    }

    private fun menu(anchor: android.view.View, p: Preset) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, R.string.edit)
        m.menu.add(0, 2, 1, R.string.activate)
        m.menu.add(0, 3, 2, R.string.duplicate)
        m.menu.add(0, 4, 3, R.string.rename)
        m.menu.add(0, 5, 4, R.string.export_one)
        m.menu.add(0, 7, 5, R.string.launch_with_preset)
        m.menu.add(0, 6, 6, R.string.delete)
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> edit(p)
                7 -> launchWith(p)
                2 -> activate(p)
                3 -> { store.save(p.copyAs(p.name + " (2)")); reload() }
                4 -> rename(p)
                5 -> { pendingExport = p; exportOne.launch("${p.name}.json") }
                6 -> AlertDialog.Builder(this).setMessage(R.string.delete_q)
                    .setPositiveButton(R.string.delete) { _, _ -> store.delete(p.id); ProfileSync.pushAll(this); reload() }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
            true
        }
        m.show()
    }

    private fun edit(p: Preset) {
        startActivity(Intent(this, PresetEditorActivity::class.java).putExtra(PresetEditorActivity.EXTRA_ID, p.id))
    }

    /** Активировать выбранный пресет и сразу открыть игру. */
    private fun launchWith(p: Preset) {
        if (GameLauncher.launch(this, pkg, p.id)) {
            b.swEnabled.isChecked = true
            reload()
        }
    }

    private fun activate(p: Preset) {
        val ap = store.profile(pkg)
        ap.activePresetId = p.id
        store.saveProfile(ap)
        ProfileSync.pushAll(this)
        reload()
    }

    private fun rename(p: Preset) {
        val et = EditText(this)
        et.setText(p.name)
        AlertDialog.Builder(this).setTitle(R.string.rename).setView(et)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                p.name = et.text.toString().ifBlank { p.name }
                store.save(p); reload()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private inner class Adapter : RecyclerView.Adapter<VH>() {
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(ItemPresetBinding.inflate(LayoutInflater.from(p.context), p, false))
        override fun getItemCount() = list.size
        override fun onBindViewHolder(h: VH, pos: Int) {
            val p = list[pos]
            val active = store.profile(pkg).activePresetId
            h.b.tvName.text = p.name
            val orient = resources.getStringArray(R.array.orientation_entries)[p.orientation.coerceIn(0, 2)]
            h.b.tvSub.text = getString(
                R.string.preset_sub2,
                if (p.screenEnabled) getString(R.string.sub_screen_on, p.cutPx) else getString(R.string.sub_screen_off),
                if (p.mapperEnabled) getString(R.string.sub_mapper_on, p.portrait.items.size, p.landscape.items.size) else getString(R.string.sub_mapper_off),
                orient
            )
            h.b.rbActive.isChecked = p.id == active || (active.isEmpty() && pos == 0)
            h.b.root.setOnClickListener { edit(p) }
            h.b.rbActive.setOnClickListener { activate(p) }
            h.b.btnPlay.setOnClickListener { launchWith(p) }
            h.b.btnMenu.setOnClickListener { menu(h.b.btnMenu, p) }
        }
    }

    private class VH(val b: ItemPresetBinding) : RecyclerView.ViewHolder(b.root)

    companion object {
        const val EXTRA_PKG = "pkg"
        const val EXTRA_LABEL = "label"
    }
}
