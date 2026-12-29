package dev.vertiplay.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import dev.vertiplay.BuildConfig
import dev.vertiplay.R
import dev.vertiplay.data.Settings
import dev.vertiplay.databinding.FragmentDiagnosticsBinding
import dev.vertiplay.diag.Report
import dev.vertiplay.mapper.Codes
import dev.vertiplay.service.DisplayUtil
import dev.vertiplay.service.ProfileSync
import dev.vertiplay.service.VertiPlayService
import dev.vertiplay.shizuku.ShizukuManager
import org.json.JSONArray
import org.json.JSONObject

/** Экран «Диагностика» (раздел 9). */
class DiagnosticsFragment : Fragment(), ShizukuManager.Listener, PadScreen {
    private var _b: FragmentDiagnosticsBinding? = null
    private val b get() = _b!!
    private val main = Handler(Looper.getMainLooper())
    private val monitorLines = ArrayDeque<String>()
    private var svcInfo: JSONObject? = null
    private var dispInfo: JSONObject? = null
    private var devices: JSONArray? = null

    private val tick = object : Runnable {
        override fun run() {
            if (_b == null) return
            fetch()
            render()
            main.postDelayed(this, 1500)
        }
    }

    override fun onPadHints(show: Boolean) { _b?.tvPadStart?.visibility = if (show) View.VISIBLE else View.GONE }
    override fun onPadPrimary(): Boolean { _b?.btnSelftest?.performClick(); return _b != null }

    override fun onCreateView(i: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        _b = FragmentDiagnosticsBinding.inflate(i, c, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ctx = requireContext()
        val st = Settings.get(ctx)
        b.swSafe.isChecked = st.safeMode
        b.swTouchviz.isChecked = st.touchViz
        b.btnSelftest.setOnClickListener { startActivity(Intent(ctx, WizardActivity::class.java)) }
        b.btnLogs.setOnClickListener { startActivity(Intent(ctx, LogActivity::class.java)) }
        b.btnResetStats.setOnClickListener { b.graph.clear() }
        b.swSafe.setOnCheckedChangeListener { _, on ->
            st.safeMode = on
            ShizukuManager.async { it.setSafeMode(on) }
            if (!on) ProfileSync.pushAll(ctx)
        }
        b.swTouchviz.setOnCheckedChangeListener { _, on ->
            st.touchViz = on
            VertiPlayService.instance?.overlay?.refreshWindows()
        }
        b.swMonitor.setOnCheckedChangeListener { _, on ->
            ShizukuManager.async { it.setMonitor(on, false) }
            if (!on) { monitorLines.clear(); b.tvMonitor.text = "" }
        }
        b.btnPickDevice.setOnClickListener { pickDevice() }
        b.btnShowTouches.setOnClickListener { toggleSetting("show_touches") }
        b.btnPointerLoc.setOnClickListener { toggleSetting("pointer_location") }
        b.btnReport.setOnClickListener { reportDialog() }
    }

    override fun onStart() {
        super.onStart()
        ShizukuManager.addListener(this)
        main.post(tick)
    }

    override fun onStop() {
        ShizukuManager.removeListener(this)
        main.removeCallbacks(tick)
        if (_b != null && b.swMonitor.isChecked) {
            b.swMonitor.isChecked = false
        }
        super.onStop()
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }

    private fun fetch() {
        val s = ShizukuManager.service ?: return
        ShizukuManager.io.execute {
            try {
                val d = JSONObject(s.diagnostics)
                val i = JSONObject(s.displayInfo)
                val dv = JSONArray(s.listInputDevices())
                main.post { svcInfo = d; dispInfo = i; devices = dv; if (_b != null) render() }
            } catch (_: Throwable) { }
        }
    }

    private fun render() {
        val bb = _b ?: return
        val ctx = requireContext()
        val sb = StringBuilder()
        val sh = ShizukuManager
        sb.append("== Shizuku ==\n")
        sb.append("state=${sh.state} ver=${sh.shizukuVersion} uid=${sh.shizukuUid} (${if (sh.shizukuUid == 0) "root" else if (sh.shizukuUid == 2000) "adb" else "?"})\n")
        sb.append("== UserService ==\n")
        val d = svcInfo
        if (d != null) {
            sb.append("uid=${d.optInt("uid")} (ожидается 2000) pid=${d.optInt("pid")} v=${d.optInt("version")}\n")
            sb.append("inject=${d.optBoolean("injectReady")} ${d.optString("initError")}\n")
            sb.append("rule=${d.optString("rule")} rot=${d.optInt("rotation")} cut=${d.optInt("appliedCut")} safe=${d.optBoolean("safe")} paused=${d.optBoolean("paused")}\n")
            sb.append("screen=${d.optInt("screenW")}x${d.optInt("screenH")}  display offset: ${d.optString("displayOffset")}\n")
            sb.append("== Foreground ==\n")
            val m = when (d.optInt("fgMethod")) { 1 -> "IActivityTaskManager" + if (d.optBoolean("fgListener")) " + TaskStackListener" else ""; 2 -> "dumpsys"; else -> "—" }
            sb.append("${d.optString("fgPkg")}/${d.optString("fgAct")}\nметод: $m, событие ${d.optLong("fgAgoMs")} мс назад\n")
            val notes = d.optJSONArray("notes")
            if (notes != null && notes.length() > 0) {
                sb.append("== Скрытые API ==\n")
                for (i in 0 until notes.length()) sb.append(notes.getString(i)).append('\n')
            }
        } else sb.append("не подключён\n")
        sb.append("== Система ==\n")
        sb.append("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) ${Build.MANUFACTURER} ${Build.MODEL}\n")
        val dm = DisplayUtil.metrics(ctx)
        sb.append("rot=${DisplayUtil.rotation(ctx)} ${DisplayUtil.refreshRate(ctx).toInt()} Hz  now=${dm.widthPixels}x${dm.heightPixels} ${dm.densityDpi}dpi\n")
        dispInfo?.let {
            sb.append("Physical size: ${it.optInt("physW")}x${it.optInt("physH")}  Override: ${if (it.optInt("ovW") > 0) "${it.optInt("ovW")}x${it.optInt("ovH")}" else "—"}\n")
            sb.append("density: ${it.optInt("physDpi")} / override ${it.optInt("ovDpi")}  wm overscan: ${it.optBoolean("hasOverscan")}\n")
        }
        sb.append("== /dev/input ==\n")
        val dv = devices
        if (dv != null) {
            for (i in 0 until dv.length()) {
                val o = dv.getJSONObject(i)
                sb.append("${o.optString("path").substringAfterLast('/')}  ${o.optString("name")}  ${o.optString("vid")}:${o.optString("pid")}  keys=${o.optInt("keys")} axes=${o.optInt("axes")}${if (o.optBoolean("gamepad")) " [PAD]" else ""}${if (o.optBoolean("readable")) "" else " (нет доступа: " + o.optString("err").ifEmpty { "?" } + ")"}\n")
            }
        }
        sb.append("выбрано: ${if (sh.gamepadConnected) sh.gamepadName else "—"}${if (sh.gamepadCompat) " (режим совместимости)" else ""}\n")
        sh.stats?.let {
            sb.append("== Задержка (программная, мкс) ==\n")
            sb.append("p50=${it.p50} p95=${it.p95} p99=${it.p99} max=${it.max} jitter=${it.jitter}\n")
            sb.append("пакетов=${it.packets} пропущено=${it.dropped} ошибок инжекции=${it.injErr} касаний=${it.active}\n")
        }
        bb.tvDiag.text = sb.toString()
    }

    override fun onStats(s: ShizukuManager.Stats) {
        _b?.graph?.push(s.p50, s.p95, s.p99)
    }

    override fun onRaw(data: IntArray) {
        val bb = _b ?: return
        var i = 0
        while (i + 3 < data.size) {
            val type = data[i]; val code = data[i + 1]; val v = data[i + 2]; val n = data[i + 3]
            val name = when (type) {
                1 -> Codes.keyName(code)
                3 -> Codes.axisName(code) + " n=" + n
                else -> "t$type c$code"
            }
            monitorLines.addLast("$name = $v")
            while (monitorLines.size > 24) monitorLines.removeFirst()
            i += 4
        }
        bb.tvMonitor.text = monitorLines.joinToString("\n")
    }

    private fun pickDevice() {
        val dv = devices ?: return
        val names = ArrayList<String>()
        val paths = ArrayList<String>()
        names.add(getString(R.string.auto_detect)); paths.add("")
        for (i in 0 until dv.length()) {
            val o = dv.getJSONObject(i)
            names.add("${o.optString("path").substringAfterLast('/')} — ${o.optString("name")}")
            paths.add(o.optString("path"))
        }
        AlertDialog.Builder(requireContext()).setTitle(R.string.pick_device)
            .setItems(names.toTypedArray()) { _, w -> ShizukuManager.async { it.setSelectedDevice(paths[w]) } }
            .show()
    }

    /** settings put system <key> 0/1 через Shizuku с возможностью выключить обратно. */
    private fun toggleSetting(key: String) {
        ShizukuManager.call("settings get system $key") { cur ->
            val on = cur.trim() == "1"
            ShizukuManager.call("settings put system $key ${if (on) 0 else 1}") {
                if (_b != null) Ui.toast(requireContext(), "$key = ${if (on) 0 else 1}")
            }
        }
    }

    private fun reportDialog() {
        val ctx = requireContext()
        AlertDialog.Builder(ctx).setTitle(R.string.report).setMessage(R.string.hide_pkgs_q)
            .setPositiveButton(R.string.yes) { _, _ -> saveReport(true) }
            .setNegativeButton(R.string.no) { _, _ -> saveReport(false) }
            .setNeutralButton(android.R.string.cancel, null).show()
    }

    private fun saveReport(hide: Boolean) {
        val ctx = requireContext()
        val f = Report.saveLocal(ctx, hide)
        AlertDialog.Builder(ctx).setTitle(R.string.report).setMessage(getString(R.string.report_saved, f.absolutePath))
            .setPositiveButton(R.string.share) { _, _ ->
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, f.readText())
                startActivity(Intent.createChooser(i, getString(R.string.share)))
            }
            .setNegativeButton(android.R.string.ok, null).show()
    }

    @Suppress("unused")
    private val v = BuildConfig.VERSION_NAME
}
