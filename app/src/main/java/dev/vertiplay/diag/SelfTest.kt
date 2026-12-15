package dev.vertiplay.diag

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import dev.vertiplay.R
import dev.vertiplay.shizuku.ShizukuManager
import org.json.JSONArray
import org.json.JSONObject

/** Мастер самопроверки: пошаговые проверки с подсказками, как исправить. */
class SelfTest(private val ctx: Context) {
    class Step(val titleRes: Int, val hintRes: Int) {
        var ok: Boolean? = null // null — ещё не проверен
        var detail = ""
    }

    val steps = listOf(
        Step(R.string.st_shizuku, R.string.st_shizuku_hint),
        Step(R.string.st_permission, R.string.st_permission_hint),
        Step(R.string.st_service, R.string.st_service_hint),
        Step(R.string.st_input, R.string.st_input_hint),
        Step(R.string.st_gamepad, R.string.st_gamepad_hint),
        Step(R.string.st_inject, R.string.st_inject_hint),
        Step(R.string.st_wm, R.string.st_wm_hint),
        Step(R.string.st_overlay, R.string.st_overlay_hint),
        Step(R.string.st_notif, R.string.st_notif_hint),
        Step(R.string.st_battery, R.string.st_battery_hint)
    )

    private val main = Handler(Looper.getMainLooper())

    /** Запускает проверки в фоне; onUpdate вызывается в главном потоке после каждого шага. */
    fun run(onUpdate: () -> Unit, onDone: () -> Unit) {
        for (s in steps) { s.ok = null; s.detail = "" }
        ShizukuManager.io.execute {
            fun set(i: Int, ok: Boolean, d: String = "") {
                steps[i].ok = ok; steps[i].detail = d
                main.post(onUpdate)
            }
            val sh = ShizukuManager
            sh.refresh()
            val running = sh.state != ShizukuManager.State.NOT_INSTALLED && sh.state != ShizukuManager.State.NOT_RUNNING
            set(0, running, "state=${sh.state} ver=${sh.shizukuVersion}")
            val granted = running && (sh.state == ShizukuManager.State.READY || sh.state == ShizukuManager.State.BINDING || sh.state == ShizukuManager.State.CONNECTED)
            set(1, granted)
            val s = sh.service
            if (s == null) {
                set(2, false, "UserService не подключён")
                for (i in 3..6) set(i, false, "—")
            } else {
                try {
                    val uid = s.uid
                    set(2, uid == 2000 || uid == 0, "uid=$uid pid=${s.pid} v=${s.version}")
                    val devs = JSONArray(s.listInputDevices())
                    var readable = 0
                    var pad = ""
                    for (i in 0 until devs.length()) {
                        val d = devs.getJSONObject(i)
                        if (d.optBoolean("readable")) readable++
                        if (d.optBoolean("gamepad") && pad.isEmpty()) pad = d.optString("name")
                    }
                    set(3, readable > 0, "event*: ${devs.length()}, читаемых: $readable")
                    set(4, pad.isNotEmpty(), pad)
                    val diag = JSONObject(s.diagnostics)
                    val ready = diag.optBoolean("injectReady")
                    if (ready && !diag.optBoolean("safe")) {
                        s.injectTap(0.5f, 0.5f, 60)
                        set(5, true, "injectInputEvent OK")
                    } else set(5, false, diag.optString("initError").ifEmpty { "безопасный режим или недоступно" })
                    if (diag.optBoolean("safe")) {
                        set(6, false, "безопасный режим")
                    } else {
                        val info = JSONObject(s.displayInfo)
                        val ph = info.optInt("physH")
                        if (ph > 0) {
                            val ok = s.applyScreenCut((ph * 0.02f).toInt(), false)
                            Thread.sleep(1500)
                            s.restoreScreen() // откат теста
                            set(6, ok, "wm size тест с откатом")
                        } else set(6, false, "wm size не прочитан")
                    }
                } catch (e: Throwable) {
                    set(5, false, e.message ?: "ошибка")
                    try { s.restoreScreen() } catch (_: Throwable) { }
                }
            }
            set(7, android.provider.Settings.canDrawOverlays(ctx))
            val n = android.os.Build.VERSION.SDK_INT < 33 ||
                ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            set(8, n)
            val pm = ctx.getSystemService(PowerManager::class.java)
            set(9, pm.isIgnoringBatteryOptimizations(ctx.packageName))
            main.post(onDone)
        }
    }
}
