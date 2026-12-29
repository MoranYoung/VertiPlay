package dev.vertiplay.ui

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.vertiplay.R
import dev.vertiplay.data.JsonStore
import dev.vertiplay.data.Template
import dev.vertiplay.data.Templates
import dev.vertiplay.databinding.FragmentAppsBinding
import dev.vertiplay.databinding.ItemAppBinding
import dev.vertiplay.service.DisplayUtil
import dev.vertiplay.service.ProfileSync
import java.util.concurrent.Executors

/** Список установленных приложений (через <queries> LAUNCHER, без QUERY_ALL_PACKAGES). */
class AppsFragment : Fragment(), PadScreen {
    class Entry(val pkg: String, val label: String, val isGame: Boolean)

    private var _b: FragmentAppsBinding? = null
    private val b get() = _b!!
    private var all: List<Entry> = emptyList()
    private var shown: List<Entry> = emptyList()
    private val main = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor()
    private val iconExec = Executors.newFixedThreadPool(2)
    private val icons = LruCache<String, Drawable>(200)
    private lateinit var store: JsonStore
    private val adapter = Adapter()
    /** false — «Мои игры» (только приложения с пресетами), true — выбор приложения для добавления. */
    private var picking = false

    override fun onPadHints(show: Boolean) { _b?.tvPadStart?.visibility = if (show) View.VISIBLE else View.GONE }
    override fun onPadPrimary(): Boolean { _b?.btnAppsMode?.performClick(); return _b != null }

    override fun onCreateView(i: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        _b = FragmentAppsBinding.inflate(i, c, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        store = JsonStore.get(requireContext())
        b.rvApps.layoutManager = LinearLayoutManager(requireContext())
        b.rvApps.adapter = adapter
        b.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, bb: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = applyFilter()
        })
        b.chipGames.setOnCheckedChangeListener { _, _ -> applyFilter() }
        b.btnAppsMode.setOnClickListener {
            picking = !picking
            b.etSearch.setText("")
            applyFilter()
        }
        load()
    }

    override fun onResume() {
        super.onResume()
        if (_b != null) applyFilter()
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }

    @Suppress("DEPRECATION")
    private fun load() {
        b.progress.visibility = View.VISIBLE
        val ctx = requireContext().applicationContext
        bg.execute {
            val pm = ctx.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list = pm.queryIntentActivities(intent, 0)
            val out = ArrayList<Entry>()
            val seen = HashSet<String>()
            for (ri in list) {
                val ai = ri.activityInfo.applicationInfo
                if (ai.packageName == ctx.packageName || !seen.add(ai.packageName)) continue
                val game = ai.category == ApplicationInfo.CATEGORY_GAME || (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
                out.add(Entry(ai.packageName, ri.loadLabel(pm).toString(), game))
            }
            out.sortBy { it.label.lowercase() }
            main.post {
                if (_b == null) return@post
                all = out
                b.progress.visibility = View.GONE
                applyFilter()
            }
        }
    }

    private fun applyFilter() {
        val bb = _b ?: return
        if (!::store.isInitialized) return
        if (!picking) {
            // «Мои игры»: сначала (и только) приложения, для которых уже созданы пресеты
            shown = all.filter { store.presets(it.pkg).isNotEmpty() }
        } else {
            val q = bb.etSearch.text.toString().trim().lowercase()
            val games = bb.chipGames.isChecked
            shown = all.filter { e ->
                (q.isEmpty() || e.label.lowercase().contains(q) || e.pkg.contains(q)) && (!games || e.isGame)
            }
        }
        bb.tvAppsTitle.setText(if (picking) R.string.apps_pick_title else R.string.apps_my_title)
        bb.btnAppsMode.setText(if (picking) R.string.apps_back else R.string.apps_add)
        bb.boxFilters.visibility = if (picking) View.VISIBLE else View.GONE
        bb.tvEmpty.visibility = if (!picking && shown.isEmpty() && bb.progress.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private inner class Adapter : RecyclerView.Adapter<VH>() {
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = VH(ItemAppBinding.inflate(LayoutInflater.from(p.context), p, false))
        override fun getItemCount() = shown.size
        override fun onBindViewHolder(h: VH, pos: Int) {
            val e = shown[pos]
            val ctx = h.b.root.context
            h.b.tvName.text = e.label
            h.b.tvPkg.text = e.pkg
            val ap = store.profiles()[e.pkg]
            val n = store.presets(e.pkg).size
            h.b.tvPresets.text = if (n > 0) ctx.getString(R.string.presets_count, n) else ""
            h.b.btnPlay.visibility = if (n > 0 && !picking) View.VISIBLE else View.GONE
            h.b.swEnabled.visibility = if (picking) View.GONE else View.VISIBLE
            h.b.btnPlay.setOnClickListener { GameLauncher.launch(ctx, e.pkg) }
            h.b.swEnabled.setOnCheckedChangeListener(null)
            h.b.swEnabled.isChecked = ap?.enabled == true
            h.b.swEnabled.setOnCheckedChangeListener { _, on -> toggle(e, on, h) }
            h.b.root.setOnClickListener {
                if (picking) addGame(e)
                else openPresets(e)
            }
            h.b.ivIcon.tag = e.pkg
            val cached = icons.get(e.pkg)
            if (cached != null) h.b.ivIcon.setImageDrawable(cached)
            else {
                h.b.ivIcon.setImageDrawable(null)
                iconExec.execute {
                    val d = try { ctx.packageManager.getApplicationIcon(e.pkg) } catch (_: Throwable) { null }
                    if (d != null) {
                        icons.put(e.pkg, d)
                        main.post { if (h.b.ivIcon.tag == e.pkg) h.b.ivIcon.setImageDrawable(d) }
                    }
                }
            }
        }
    }

    private class VH(val b: ItemAppBinding) : RecyclerView.ViewHolder(b.root)

    private fun openPresets(e: Entry) {
        val ctx = requireContext()
        startActivity(Intent(ctx, AppPresetsActivity::class.java).putExtra(AppPresetsActivity.EXTRA_PKG, e.pkg).putExtra(AppPresetsActivity.EXTRA_LABEL, e.label))
    }

    /** Если у приложения нет пресетов — создаётся стартовый по шаблону GameSir Taco. */
    private fun ensureStarterPreset(e: Entry, on: Boolean) {
        val ctx = requireContext()
        val ap = store.profile(e.pkg)
        ap.enabled = on
        if (on && store.presets(e.pkg).isEmpty()) {
            val p = Templates.create(Template.TACO, e.pkg, getString(R.string.preset_vertical), DisplayUtil.physHeight(ctx))
            p.orientation = 1
            store.save(p)
            ap.activePresetId = p.id
        }
        store.saveProfile(ap)
        ProfileSync.pushAll(ctx)
    }

    /** Добавление игры из полного списка: создаём пресет, возвращаемся в «Мои игры» и открываем настройки игры. */
    private fun addGame(e: Entry) {
        ensureStarterPreset(e, true)
        Ui.toast(requireContext(), R.string.apps_added)
        picking = false
        _b?.etSearch?.setText("")
        applyFilter()
        openPresets(e)
    }

    /** Включение/выключение приложения переключателем. */
    private fun toggle(e: Entry, on: Boolean, h: VH) {
        ensureStarterPreset(e, on)
        h.b.tvPresets.text = getString(R.string.presets_count, store.presets(e.pkg).size)
        h.b.btnPlay.visibility = View.VISIBLE
    }
}
