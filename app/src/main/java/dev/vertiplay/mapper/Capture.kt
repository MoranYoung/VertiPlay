package dev.vertiplay.mapper

import android.os.Handler
import android.os.Looper
import dev.vertiplay.shizuku.ShizukuManager

/**
 * Мастер «Нажми кнопку»: захват первого нажатия/движения на геймпаде.
 * Включает монитор сервиса с подавлением маппинга, чтобы нажатие не ушло в игру.
 */
object Capture {
    class Result(val button: Int, val stickX: Int, val stickY: Int)

    private val main = Handler(Looper.getMainLooper())
    private var active: ShizukuManager.Listener? = null
    private var timeout: Runnable? = null

    fun isActive(): Boolean = active != null

    /** Запуск захвата. onResult(null) — по таймауту/ошибке/отмене. */
    fun start(timeoutMs: Long = 10_000, onResult: (Result?) -> Unit) {
        cancel()
        if (ShizukuManager.service == null) { onResult(null); return }
        val l = object : ShizukuManager.Listener {
            override fun onRaw(data: IntArray) {
                var i = 0
                while (i + 3 < data.size) {
                    val r = decode(data[i], data[i + 1], data[i + 2], data[i + 3])
                    i += 4
                    if (r != null) { finish(); onResult(r); return }
                }
            }
        }
        active = l
        ShizukuManager.addListener(l)
        ShizukuManager.async { it.setMonitor(true, true) }
        val t = Runnable { if (active === l) { finish(); onResult(null) } }
        timeout = t
        main.postDelayed(t, timeoutMs)
    }

    /**
     * Непрерывное прослушивание: каждый пакет событий геймпада (одно физическое действие) даёт один результат.
     * Используется редактором раскладки: «нажал кнопку на геймпаде → она появилась на экране».
     * Работает до [cancel]. Возвращает false, если нет связи с сервисом.
     */
    fun startContinuous(onResult: (Result) -> Unit): Boolean {
        cancel()
        if (ShizukuManager.service == null) return false
        val l = object : ShizukuManager.Listener {
            override fun onRaw(data: IntArray) {
                var i = 0
                while (i + 3 < data.size) {
                    val r = decode(data[i], data[i + 1], data[i + 2], data[i + 3])
                    i += 4
                    if (r != null) { onResult(r); return }
                }
            }
        }
        active = l
        ShizukuManager.addListener(l)
        ShizukuManager.async { it.setMonitor(true, true) }
        return true
    }

    fun cancel() {
        if (active != null) finish()
    }

    private fun finish() {
        active?.let { ShizukuManager.removeListener(it) }
        active = null
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
        ShizukuManager.async { it.setMonitor(false, false) }
    }

    private fun decode(type: Int, code: Int, value: Int, norm: Int): Result? {
        if (type == 1 && value == 1 && code in 1 until Codes.MAX_KEY) return Result(code, 0, 0)
        if (type == 3 && code in 0 until Codes.MAX_ABS) {
            if (code == Codes.ABS_HAT0X || code == Codes.ABS_HAT0Y) {
                if (value == 0) return null
                val s = when {
                    code == Codes.ABS_HAT0Y && value < 0 -> Codes.HAT_UP
                    code == Codes.ABS_HAT0Y -> Codes.HAT_DOWN
                    value < 0 -> Codes.HAT_LEFT
                    else -> Codes.HAT_RIGHT
                }
                return Result(s, 0, 0)
            }
            val btn = when {
                norm >= 700 -> Codes.AXIS_POS + code
                norm <= -700 -> Codes.AXIS_NEG + code
                else -> return null
            }
            val x = when (code) { 0, 1 -> 0; 3, 4 -> 3; 2, 5 -> 2; 9, 10 -> 9; else -> code }
            val y = when (x) { 0 -> 1; 3 -> 4; 2 -> 5; 9 -> 10; else -> code + 1 }
            return Result(btn, Codes.AXIS_POS + x, Codes.AXIS_POS + y)
        }
        return null
    }
}
