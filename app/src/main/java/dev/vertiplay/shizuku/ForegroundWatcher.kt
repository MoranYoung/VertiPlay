package dev.vertiplay.shizuku

import android.content.ComponentName
import android.os.Binder
import android.os.Handler
import android.os.Parcel
import android.os.SystemClock
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Определение приложения на переднем плане (раздел 4.1).
 * Способ 1: IActivityTaskManager — слушатель стека задач (любой колбэк = «пора перечитать»)
 *           + быстрый бинder-запрос getFocusedRootTaskInfo.
 * Способ 2 (запасной): опрос «dumpsys activity activities» каждые ~400 мс.
 * Всё выполняется в потоке переданного Handler.
 */
class ForegroundWatcher(
    private val h: Handler,
    private val onChange: (pkg: String, act: String, method: Int) -> Unit
) {
    @Volatile var method = 0            // 1 — ATM, 2 — dumpsys
    @Volatile var listenerRegistered = false
    @Volatile var lastEventAt = 0L
    @Volatile var lastPkg = ""
    @Volatile var lastAct = ""

    private var running = false
    private var atm: Any? = null
    private var getFocused: Method? = null
    private var topField: Field? = null
    private var failures = 0
    private var inited = false

    private val listenerBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            // Любой колбэк ITaskStackListener (oneway) — повод перечитать фокус
            h.post { if (running) refresh() }
            return true
        }
    }

    private val pollRun = object : Runnable {
        override fun run() {
            if (!running) return
            refresh()
            h.postDelayed(this, if (listenerRegistered && method == 1) 1500L else 400L)
        }
    }

    fun start() {
        if (running) return
        running = true
        if (!inited) init()
        h.post(pollRun)
    }

    fun stop() {
        running = false
        h.removeCallbacks(pollRun)
        lastPkg = ""
        lastAct = ""
    }

    fun forceRefresh() {
        h.post { if (running) { lastPkg = ""; refresh() } }
    }

    private fun init() {
        inited = true
        try {
            val binder = Hidden.getService("activity_task")
            if (binder != null) {
                atm = Hidden.asInterface("android.app.IActivityTaskManager\$Stub", binder)
                val cls = Class.forName("android.app.IActivityTaskManager")
                getFocused = Hidden.findMethod(cls, arrayOf("getFocusedRootTaskInfo", "getFocusedStackInfo"))
                if (atm != null && getFocused != null) method = 1
                registerListener(cls)
            }
        } catch (e: Throwable) {
            Hidden.note("IActivityTaskManager")
        }
        if (method == 0) method = 2
    }

    private fun registerListener(cls: Class<*>) {
        try {
            val iface = Class.forName("android.app.ITaskStackListener")
            val proxy = Proxy.newProxyInstance(ForegroundWatcher::class.java.classLoader, arrayOf(iface)) { _, m, _ ->
                if (m.name == "asBinder") listenerBinder else null
            }
            cls.getMethod("registerTaskStackListener", iface).invoke(atm, proxy)
            listenerRegistered = true
        } catch (e: Throwable) {
            listenerRegistered = false
            Hidden.note("IActivityTaskManager.registerTaskStackListener")
        }
    }

    /**
     * Игнорируются только «прозрачные» системные окна, которые не означают смену приложения
     * (клавиатура, диалоги разрешений, выбор приложения).
     * Рабочий стол, экран «Недавние», шторка/экран блокировки (SystemUI) и сам VertiPlay игнорироваться НЕ должны:
     * иначе при сворачивании игры правила (размер экрана, кнопки, маппер) оставались бы включёнными для всей системы.
     */
    private fun ignored(pkg: String, @Suppress("UNUSED_PARAMETER") cls: String): Boolean = pkg in IGNORE

    fun refresh() {
        var r: Array<String>? = if (method == 1) queryAtm() else queryDumpsys()
        if (r == null) {
            failures++
            if (method == 1 && failures >= 3) method = 2
            return
        }
        failures = 0
        if (ignored(r[0], r[1])) return
        if (r[0] != lastPkg || r[1] != lastAct) {
            lastPkg = r[0]; lastAct = r[1]
            lastEventAt = SystemClock.uptimeMillis()
            onChange(r[0], r[1], method)
        }
        r = null
    }

    private fun queryAtm(): Array<String>? {
        return try {
            val info = getFocused?.invoke(atm) ?: return null
            var f = topField
            if (f == null || f.declaringClass != info.javaClass && !f.declaringClass.isAssignableFrom(info.javaClass)) {
                f = info.javaClass.getField("topActivity")
                topField = f
            }
            val cn = f!!.get(info) as? ComponentName ?: return null
            arrayOf(cn.packageName, cn.className)
        } catch (e: Throwable) {
            Hidden.note("RootTaskInfo.topActivity")
            null
        }
    }

    private fun queryDumpsys(): Array<String>? {
        val r = Shell.run("dumpsys activity activities | grep -E 'topResumedActivity|ResumedActivity'", 3000)
        if (r.out.isBlank()) return null
        // Форматы Android 11–16: «topResumedActivity=ActivityRecord{... u0 pkg/cls t12}», «mResumedActivity: ...»
        val re = Regex("ActivityRecord\\{[^ ]+ u\\d+ ([\\w.]+)/([\\w.$]+)")
        for (line in r.out.lines()) {
            if (!line.contains("topResumedActivity") && !line.contains("ResumedActivity")) continue
            val m = re.find(line) ?: continue
            var cls = m.groupValues[2]
            if (cls.startsWith(".")) cls = m.groupValues[1] + cls
            return arrayOf(m.groupValues[1], cls)
        }
        return null
    }

    companion object {
        private val IGNORE = hashSetOf(
            "android", "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.android.intentresolver", "com.google.android.inputmethod.latin",
            "com.samsung.android.honeyboard", "com.android.inputmethod.latin"
        )
    }
}
