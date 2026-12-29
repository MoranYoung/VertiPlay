package dev.vertiplay.shizuku

import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import dev.vertiplay.BuildConfig
import dev.vertiplay.IPrivilegedService
import dev.vertiplay.IServiceCallback
import dev.vertiplay.data.Preset
import dev.vertiplay.data.Special
import dev.vertiplay.diag.LatencyStats
import dev.vertiplay.mapper.MapperEngine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.system.exitProcess

/**
 * Привилегированный процесс (Shizuku UserService, uid shell).
 * Здесь: чтение evdev, маппинг, инжекция касаний, wm size, наблюдение за foreground,
 * dead-man switch (аварийный сброс экрана при смерти клиента).
 */
class UserService : IPrivilegedService.Stub(), MapperEngine.Host, InputReader.Sink {

    private class Rule(
        val pkg: String, val cut: Int, val landCut: Boolean, val comp: Boolean,
        val dnd: Boolean, val preset: Preset,
        /** false — в пресете выключен маппер экранных кнопок (остаётся только смена разрешения). */
        val mapper: Boolean = true,
        /** прижимать уменьшенную картинку к верху экрана (с пересчётом настоящих касаний) */
        val shift: Boolean = true
    )

    private val ht = HandlerThread("vp-ctl").also { it.start() }
    private val h = Handler(ht.looper)
    private val ctl = Any()

    private val touch = TouchInjector()
    private val bridge = TouchBridge(touch)
    private val stats = LatencyStats()
    private val engine = MapperEngine(touch, this)
    private val reader: InputReader
    private val display = DisplayController()
    private val watcher: ForegroundWatcher

    @Volatile private var cb: IServiceCallback? = null
    private var token: IBinder? = null
    private var death: IBinder.DeathRecipient? = null

    private var rules = HashMap<String, Rule>()
    private var debounceMs = 400
    private var active: Rule? = null
    private var rotation = 0
    private var manualCut = -1
    private var manualComp = false
    private var appliedCut = 0
    private var fgPkg = ""
    private var safe = false
    private var visualizer = false
    private var dndOriginal: String? = null
    private var initError: String? = null
    private val visBuf = FloatArray(30)
    private var lastSig = -1L
    private var lastMask = -1L
    private var lastDirs = FloatArray(0)
    private var shiftActive = false
    private var shiftFailed = false
    /** Экран выключен/заблокирован: правила не применяются, пока не вернётся интерактивность. */
    @Volatile private var suspended = false

    init {
        Hidden.bypass()
        initError = touch.init()
        if (initError != null) Log.w(TAG, "init: $initError")
        reader = InputReader(engine, touch, stats, this)
        reader.start()
        watcher = ForegroundWatcher(h) { p, a, m -> onForeground(p, a, m) }
    }

    // Запуск таймера статистики — после инициализации всех свойств (порядок инициализации Kotlin)
    private fun startTimers() {
        h.postDelayed(statsRun, 1000)
    }

    // ================= периодические задачи =================

    private val statsRun = object : Runnable {
        override fun run() {
            val c = cb
            if (c != null) {
                val s = stats.snapshot()
                try {
                    c.onStats(s.p50, s.p95, s.p99, s.max, touch.activeCount, reader.packets, reader.dropped, touch.errors, s.jitter)
                } catch (_: Throwable) { }
            }
            h.postDelayed(this, 1000)
        }
    }

    private val visRun = object : Runnable {
        override fun run() {
            if (!visualizer) return
            val c = cb
            if (c != null) {
                val n = touch.snapshot(visBuf)
                var sig = n.toLong()
                for (i in 0 until n) sig = sig * 31 + java.lang.Float.floatToIntBits(visBuf[i])
                try {
                    if (sig != lastSig) { lastSig = sig; c.onPointers(visBuf.copyOf(n)) }
                    val m = engine.activeMask
                    if (m != lastMask) { lastMask = m; c.onActiveBindings(m) }
                    val dirs = engine.snapshotLive()
                    if (!dirs.contentEquals(lastDirs)) { lastDirs = dirs; c.onDirections(dirs) }
                } catch (_: Throwable) { }
            }
            h.postDelayed(this, 33)
        }
    }

    private inline fun cbDo(f: (IServiceCallback) -> Unit) {
        val c = cb ?: return
        try { f(c) } catch (_: Throwable) { }
    }

    init {
        startTimers()
    }

    // ================= Host / Sink =================

    override fun onSpecial(action: Int) {
        when (action) {
            Special.PAUSE -> engine.requestPaused(!engine.paused)
            Special.RESET_SCREEN -> h.post { emergencyReset() }
            Special.SCREENSHOT -> Thread { Shell.run("input keyevent 120", 3000) }.start()
        }
        cbDo { it.onSpecial(action) }
    }

    override fun gamepad(connected: Boolean, name: String, compat: Boolean) {
        cbDo { it.onGamepadChanged(connected, name, compat) }
    }

    override fun raw(data: IntArray) {
        cbDo { it.onRawEvents(data) }
    }

    override fun error(msg: String) {
        Log.w(TAG, msg)
        cbDo { it.onError(msg) }
    }

    override fun pads(json: String) {
        cbDo { it.onGamepadsDetected(json) }
    }

    // ================= логика foreground / правил =================

    private fun onForeground(pkg: String, act: String, method: Int) {
        synchronized(ctl) {
            fgPkg = pkg
            cbDo { it.onForegroundChanged(pkg, act, method) }
            val r = if (suspended) null else rules[pkg]
            if (r != null) {
                h.removeCallbacks(restoreRun)
                if (active?.pkg != pkg) activate(r)
            } else if (active != null) {
                h.removeCallbacks(restoreRun)
                h.postDelayed(restoreRun, debounceMs.toLong()) // анти-дребезг возврата
            }
        }
    }

    private val restoreRun = Runnable { synchronized(ctl) { deactivate() } }

    private fun activate(r: Rule) {
        active = r
        manualCut = -1
        touch.enabled = !safe
        engine.setPreset(if (r.mapper) r.preset else null)
        engine.orientation = rotation and 1
        if (!safe) {
            applyScreen()
            if (r.dnd) enableDnd()
        }
        reader.preferName = r.preset.gamepadName
        reader.setWanted(r.mapper)
        cbDo { it.onRuleChanged(r.pkg) }
    }

    private fun deactivate() {
        if (active == null) return
        reader.setWanted(false)
        reader.preferName = ""
        engine.requestRelease()
        engine.setPreset(null)
        touch.cancelAll()
        restoreScreenInternal()
        restoreDnd()
        active = null
        manualCut = -1
        cbDo { it.onRuleChanged("") }
    }

    private fun applyScreen() {
        val r = active ?: return
        val land = (rotation and 1) == 1
        val want = if (manualCut >= 0) manualCut else if (land && !r.landCut) 0 else r.cut
        val comp = if (manualCut >= 0) manualComp else r.comp
        doApply(want, comp)
    }

    private fun doApply(want: Int, comp: Boolean) {
        if (safe) return
        if (want == appliedCut && (want == 0 || display.applied)) {
            refreshShift()
            return
        }
        if (want > 0) {
            val err = display.applyCut(want, comp)
            if (err != null) {
                cbDo { it.onError(err) }
                return
            }
            appliedCut = want
        } else {
            stopShift()
            display.restore()
            appliedCut = 0
        }
        val sz = display.logical(rotation)
        touch.w = sz[0]; touch.h = sz[1]
        refreshShift()
        cbDo { it.onScreenChanged(appliedCut > 0, sz[0], sz[1]) }
    }

    // ================= картинка у верхнего края + пересчёт касаний =================

    private val shiftRun = object : Runnable {
        override fun run() {
            if (!shiftActive) return
            synchronized(ctl) {
                if (!shiftActive) return
                val w = display.ovW
                val hh = display.ovH
                if (w > 0 && hh > 0) {
                    // DisplayManagerService может вернуть центрирование (поворот, смена размера) — повторяем
                    DisplayShifter.setProjection(w, hh, 0)
                    bridge.visH = hh
                }
                if (!bridge.isRunning) {
                    // тачскрин пропал / мост упал: возвращаем картинку по центру, чтобы сенсор совпадал с кадром
                    stopShift(true)
                    shiftFailed = true
                    cbDo { it.onError("Мост касаний остановился — картинка возвращена по центру") }
                    return
                }
            }
            h.postDelayed(this, 700)
        }
    }

    private fun refreshShift() {
        val want = appliedCut > 0 && display.applied && !safe && (rotation and 1) == 0 && active?.shift == true
        if (!want) {
            if (appliedCut == 0) shiftFailed = false
            stopShift()
            return
        }
        if (shiftActive) {
            h.removeCallbacks(shiftRun)
            h.post(shiftRun)
        } else startShift()
    }

    private fun startShift() {
        if (shiftActive || shiftFailed) return
        val w = display.ovW
        val hh = display.ovH
        if (w <= 0 || hh <= 0 || display.physH <= hh) return
        val e1 = DisplayShifter.setProjection(w, hh, 0)
        if (e1 != null) {
            shiftFailed = true
            Log.w(TAG, "shift: $e1")
            cbDo { it.onError("Прижатие к верху недоступно на этой прошивке: ${e1.take(90)}") }
            return
        }
        val e2 = bridge.start(display.physW, display.physH, hh)
        if (e2 != null) {
            DisplayShifter.setProjection(w, hh, (display.physH - hh) / 2)
            shiftFailed = true
            Log.w(TAG, "bridge: $e2")
            cbDo { it.onError("Не удалось пересчитать настоящие касания — картинка остаётся по центру ($e2)") }
            return
        }
        shiftActive = true
        h.removeCallbacks(shiftRun)
        h.postDelayed(shiftRun, 150)
    }

    private fun stopShift(center: Boolean = false) {
        h.removeCallbacks(shiftRun)
        val was = shiftActive
        shiftActive = false
        bridge.stop()
        if (center && was) {
            val w = display.ovW
            val hh = display.ovH
            if (w > 0 && hh > 0 && display.physH > hh) DisplayShifter.setProjection(w, hh, (display.physH - hh) / 2)
        }
    }

    private fun restoreScreenInternal() {
        manualCut = -1
        doApply(0, false)
    }

    private fun enableDnd() {
        if (dndOriginal != null) return
        dndOriginal = Shell.run("settings get global zen_mode", 3000).out.trim()
        Shell.run("settings put global zen_mode 1", 3000)
    }

    private fun restoreDnd() {
        val o = dndOriginal ?: return
        dndOriginal = null
        val v = o.toIntOrNull() ?: 0
        Shell.run("settings put global zen_mode $v", 3000)
    }

    /** Dead-man switch и аварийный путь: вернуть экран и отпустить касания. */
    private fun onClientDied() {
        Log.w(TAG, "Клиент умер — аварийный сброс экрана")
        synchronized(ctl) {
            h.removeCallbacks(restoreRun)
            reader.setWanted(false)
            reader.monitor = false
            reader.setPresence(false)
            engine.requestRelease()
            touch.cancelAll()
            stopShift()
            display.emergency()
            appliedCut = 0
            restoreDnd()
            active = null
            watcher.stop()
            visualizer = false
            cb = null
            token = null
            death = null
            // Клиента нет (приложение закрыто/убито): сервис держать незачем — иначе привилегированный
            // процесс (и захват геймпада) остаются жить. Если клиент успел перерегистрироваться — не трогаем.
            h.postDelayed({ if (cb == null) destroy() }, 1500)
        }
    }

    // ================= AIDL =================

    override fun destroy() {
        try {
            synchronized(ctl) {
                reader.shutdown()
                touch.cancelAll()
                stopShift()
                if (display.applied || appliedCut > 0) display.emergency()
                restoreDnd()
            }
        } catch (_: Throwable) { }
        exitProcess(0)
    }

    override fun getVersion(): Int = BuildConfig.VERSION_CODE
    override fun getUid(): Int = Process.myUid()
    override fun getPid(): Int = Process.myPid()

    override fun registerClient(t: IBinder, c: IServiceCallback) {
        synchronized(ctl) {
            unlinkDeath()
            val dr = IBinder.DeathRecipient { onClientDied() }
            try {
                t.linkToDeath(dr, 0)
                c.asBinder().linkToDeath(dr, 0)
            } catch (e: Throwable) {
                Log.w(TAG, "linkToDeath: ${e.message}")
            }
            token = t; death = dr; cb = c
            reader.setPresence(true)
            watcher.start()
            h.post { display.read() }
        }
    }

    override fun unregisterClient() {
        synchronized(ctl) {
            h.removeCallbacks(restoreRun)
            deactivate()
            reader.monitor = false
            reader.setPresence(false)
            watcher.stop()
            visualizer = false
            unlinkDeath()
            cb = null; token = null; death = null
        }
    }

    private fun unlinkDeath() {
        val d = death
        val t = token
        if (d != null && t != null) {
            try { t.unlinkToDeath(d, 0) } catch (_: Throwable) { }
        }
    }

    override fun setWatchRules(rulesJson: String, debounceMs: Int) {
        synchronized(ctl) {
            this.debounceMs = debounceMs.coerceIn(0, 5000)
            val m = HashMap<String, Rule>()
            try {
                val a = JSONArray(rulesJson)
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val p = Preset.fromJson(o.getJSONObject("preset"))
                    m[o.getString("pkg")] = Rule(
                        o.getString("pkg"), o.optInt("cut", 0), o.optBoolean("landCut", false),
                        o.optBoolean("comp", false), o.optBoolean("dnd", false), p,
                        o.optBoolean("mapper", true), o.optBoolean("shift", true)
                    )
                }
            } catch (e: Exception) {
                error("Правила: ${e.message}")
                return
            }
            rules = m
            val cur = active
            if (cur != null) {
                val nr = m[cur.pkg]
                if (nr == null) {
                    h.removeCallbacks(restoreRun)
                    deactivate()
                } else {
                    active = nr
                    engine.setPreset(if (nr.mapper) nr.preset else null)
                    reader.preferName = nr.preset.gamepadName
                    reader.setWanted(nr.mapper)
                    if (manualCut < 0) applyScreen()
                    if (nr.dnd) enableDnd() else restoreDnd()
                }
            } else {
                val r = if (suspended) null else m[fgPkg]
                if (r != null) activate(r) else watcher.forceRefresh()
            }
        }
    }

    override fun setScreenState(rotation: Int, width: Int, height: Int) {
        synchronized(ctl) {
            val rotChanged = this.rotation != rotation
            this.rotation = rotation
            if (width > 0 && height > 0) { touch.w = width; touch.h = height }
            engine.orientation = rotation and 1
            if (rotChanged && active != null && manualCut < 0) applyScreen()
            if (rotChanged) refreshShift()
        }
        reader.wake()
    }

    /** Экран выключен/включён: при выключении правила снимаются (экран и маппер возвращаются в норму). */
    override fun setInteractive(on: Boolean) {
        synchronized(ctl) {
            suspended = !on
            if (!on) {
                h.removeCallbacks(restoreRun)
                deactivate()
            } else {
                watcher.forceRefresh()
            }
        }
    }

    override fun setMapperPaused(paused: Boolean) {
        engine.requestPaused(paused)
        reader.wake()
    }

    override fun setSafeMode(safe: Boolean) {
        synchronized(ctl) {
            this.safe = safe
            touch.enabled = !safe
            if (safe) {
                engine.requestRelease()
                touch.cancelAll()
                stopShift()
                if (appliedCut > 0 || display.applied) { display.restore(); appliedCut = 0 }
            } else if (active != null) {
                applyScreen()
            }
        }
        reader.wake()
    }

    override fun setBlockSystemInput(block: Boolean) {
        reader.grabEnabled = block
        reader.wake()
    }

    override fun setSelectedDevice(path: String) {
        reader.setSelected(path)
    }

    override fun setMonitor(on: Boolean, suppressMapping: Boolean) {
        reader.suppress = on && suppressMapping
        reader.monitor = on
        if (on && suppressMapping) {
            engine.requestRelease()
        }
        reader.wake()
    }

    override fun setVisualizer(on: Boolean) {
        h.post {
            if (on && !visualizer) {
                visualizer = true
                lastSig = -1L; lastMask = -1L; lastDirs = FloatArray(0)
                h.post(visRun)
            } else if (!on) {
                visualizer = false
            }
        }
    }

    override fun listInputDevices(): String {
        return try { InputDevices.toJson(InputDevices.scan()) } catch (e: Throwable) { "[]" }
    }

    override fun getDisplayInfo(): String {
        synchronized(ctl) {
            display.read()
            return display.toJson().toString()
        }
    }

    override fun getDiagnostics(): String {
        val o = JSONObject()
        o.put("uid", Process.myUid()).put("pid", Process.myPid()).put("version", BuildConfig.VERSION_CODE)
        o.put("fgMethod", watcher.method).put("fgListener", watcher.listenerRegistered)
        o.put("fgPkg", watcher.lastPkg).put("fgAct", watcher.lastAct)
        o.put("fgAgoMs", if (watcher.lastEventAt == 0L) -1L else SystemClock.uptimeMillis() - watcher.lastEventAt)
        o.put("device", reader.currentName).put("compat", reader.compat)
        o.put("readerWanted", reader.wanted).put("injectReady", touch.ready)
        o.put("inputGrabbed", reader.grabbed)
        o.put("initError", initError ?: "")
        o.put("rule", active?.pkg ?: "")
        o.put("rotation", rotation).put("appliedCut", appliedCut).put("safe", safe)
        o.put("packets", reader.packets).put("injectErrors", touch.errors)
        o.put("screenW", touch.w).put("screenH", touch.h)
        o.put("paused", engine.paused)
        o.put("displayOffset", display.probeOffset())
        val notes = JSONArray()
        for (n in Hidden.notes()) notes.put(n)
        o.put("notes", notes)
        return o.toString()
    }

    override fun applyScreenCut(cutPx: Int, compDensity: Boolean): Boolean {
        synchronized(ctl) {
            manualCut = cutPx.coerceAtLeast(0)
            manualComp = compDensity
            val before = appliedCut
            doApply(manualCut, compDensity)
            return appliedCut == manualCut || (manualCut == 0 && before == 0)
        }
    }

    override fun restoreScreen() {
        synchronized(ctl) { restoreScreenInternal() }
    }

    override fun emergencyReset() {
        synchronized(ctl) {
            stopShift()
            display.emergency()
            appliedCut = 0
            manualCut = -1
            val sz = display.logical(rotation)
            touch.w = sz[0]; touch.h = sz[1]
            cbDo { it.onScreenChanged(false, sz[0], sz[1]) }
        }
    }

    override fun runCommand(cmd: String): String {
        val c = cmd.trim()
        if (c.isEmpty() || c.length > 300) return "error: bad command"
        for (ch in ";|&`\n\r<>") if (c.indexOf(ch) >= 0) return "error: forbidden character"
        if (c.contains("$(")) return "error: forbidden"
        if (ALLOWED.none { c.startsWith(it) }) return "error: not allowed"
        if (c.startsWith("grep ") && c.contains("..")) return "error: forbidden"
        val r = Shell.run(c, 6000)
        return r.out
    }

    override fun injectTap(nx: Float, ny: Float, durationMs: Int) {
        Thread {
            val id = 9
            touch.down(id, nx * touch.w, ny * touch.h)
            try { Thread.sleep(durationMs.toLong().coerceIn(10L, 2000L)) } catch (_: InterruptedException) { }
            touch.up(id)
        }.start()
    }

    companion object {
        private const val TAG = "VertiPlaySvc"
        private val ALLOWED = arrayOf(
            "wm ", "settings put ", "settings get ", "settings delete ", "appops set ", "pm grant ",
            "am start ", "am force-stop ", "input keyevent ", "dumpsys activity ", "cmd statusbar ",
            // чтение заряда периферии (геймпад): только sysfs power_supply, только чтение
            "grep -H -s . /sys/class/power_supply/"
        )
    }
}
