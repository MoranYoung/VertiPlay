package dev.vertiplay.shizuku

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import java.lang.reflect.Method

/**
 * Инжекция мультитач-событий через IInputManager.injectInputEvent (режим ASYNC).
 * Выполняется в процессе UserService (uid shell). Горячий путь: без новых объектов —
 * массивы PointerProperties/PointerCoords создаются один раз.
 */
class TouchInjector {
    @Volatile var w = 1080
    @Volatile var h = 2400
    @Volatile var enabled = true
    @Volatile var jitter = false
    @Volatile var errors = 0L

    private val lock = Any()
    private val props = Array(MAX) { MotionEvent.PointerProperties().also { p -> p.toolType = MotionEvent.TOOL_TYPE_FINGER } }
    private val coords = Array(MAX) { MotionEvent.PointerCoords().also { c -> c.pressure = 1f; c.size = 1f } }
    private val order = IntArray(MAX)
    private val active = BooleanArray(MAX)
    private val px = FloatArray(MAX)
    private val py = FloatArray(MAX)
    private var count = 0
    private var downTime = 0L
    private var dirty = false
    private var jflip = false

    private var target: Any? = null
    private var injectM: Method? = null
    private var setDisplayM: Method? = null
    private val args = arrayOfNulls<Any>(2)
    private val argDisplay = arrayOfNulls<Any>(1)
    private val modeAsync: Any = 0
    private val displayZero: Any = 0

    /** Подготовка рефлексии. Возвращает текст ошибки или null. */
    fun init(): String? {
        return try {
            val binder = Hidden.getService("input") ?: return "Служба input недоступна"
            target = Hidden.asInterface("android.hardware.input.IInputManager\$Stub", binder)
            if (target == null) return "IInputManager недоступен"
            val iface = Class.forName("android.hardware.input.IInputManager")
            injectM = iface.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            try {
                setDisplayM = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
            } catch (e: Throwable) {
                Hidden.note("InputEvent.setDisplayId")
            }
            args[1] = modeAsync
            argDisplay[0] = displayZero
            null
        } catch (e: Throwable) {
            Hidden.note("IInputManager.injectInputEvent")
            "injectInputEvent: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    val ready: Boolean get() = target != null && injectM != null

    val activeCount: Int get() = count

    fun isActive(id: Int): Boolean = id in 0 until MAX && active[id]

    fun down(id: Int, x: Float, y: Float) {
        synchronized(lock) {
            if (id !in 0 until MAX || active[id] || count >= MAX) return
            px[id] = clampX(x); py[id] = clampY(y)
            active[id] = true
            order[count++] = id
            if (count == 1) {
                downTime = SystemClock.uptimeMillis()
                fire(MotionEvent.ACTION_DOWN)
            } else {
                fire(MotionEvent.ACTION_POINTER_DOWN or ((count - 1) shl SHIFT))
            }
            dirty = false
        }
    }

    fun move(id: Int, x: Float, y: Float) {
        synchronized(lock) {
            if (id !in 0 until MAX || !active[id]) return
            val nx = clampX(x)
            val ny = clampY(y)
            if (nx != px[id] || ny != py[id]) {
                px[id] = nx; py[id] = ny
                dirty = true
            }
        }
    }

    /** Один ACTION_MOVE на пакет со всеми активными указателями (коалесцирование). */
    fun flushMove() {
        synchronized(lock) {
            if (dirty && count > 0) {
                fire(MotionEvent.ACTION_MOVE)
            }
            dirty = false
        }
    }

    fun up(id: Int) {
        synchronized(lock) {
            if (id !in 0 until MAX || !active[id]) return
            var idx = 0
            for (k in 0 until count) if (order[k] == id) { idx = k; break }
            if (count == 1) {
                fire(MotionEvent.ACTION_UP)
            } else {
                fire(MotionEvent.ACTION_POINTER_UP or (idx shl SHIFT))
            }
            for (k in idx until count - 1) order[k] = order[k + 1]
            count--
            active[id] = false
            dirty = false
        }
    }

    /** Мягко отпустить всё (ACTION_UP). */
    fun releaseAll() {
        synchronized(lock) {
            while (count > 0) up(order[count - 1])
        }
    }

    /** Отмена жеста (ошибка, выход из приложения). */
    fun cancelAll() {
        synchronized(lock) {
            if (count > 0) fire(MotionEvent.ACTION_CANCEL)
            for (k in 0 until MAX) active[k] = false
            count = 0
            dirty = false
        }
    }

    /** Снимок активных касаний: [id, x, y]*N. Возвращает число float. */
    fun snapshot(out: FloatArray): Int {
        synchronized(lock) {
            var n = 0
            for (k in 0 until count) {
                if (n + 3 > out.size) break
                val id = order[k]
                out[n++] = id.toFloat(); out[n++] = px[id]; out[n++] = py[id]
            }
            return n
        }
    }

    private fun clampX(v: Float): Float {
        val m = (w - 1).toFloat()
        return if (v < 0f) 0f else if (v > m) m else v
    }

    private fun clampY(v: Float): Float {
        val m = (h - 1).toFloat()
        return if (v < 0f) 0f else if (v > m) m else v
    }

    private fun fire(action: Int) {
        if (!enabled) return
        val m = injectM ?: return
        val t = target ?: return
        val n = count
        var jx = 0f
        var jy = 0f
        if (jitter && action == MotionEvent.ACTION_MOVE) {
            jflip = !jflip
            jx = if (jflip) 1f else -1f
            jy = jx
        }
        for (k in 0 until n) {
            val id = order[k]
            props[k].id = id
            coords[k].x = px[id] + jx
            coords[k].y = py[id] + jy
        }
        val now = SystemClock.uptimeMillis()
        val ev = MotionEvent.obtain(
            downTime, now, action, n, props, coords, 0, 0, 1f, 1f, 0, 0,
            InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        try {
            val sd = setDisplayM
            if (sd != null) RawInvoker.call(sd, ev, argDisplay)
            args[0] = ev
            val ok = RawInvoker.call(m, t, args)
            if (ok != true) errors++
        } catch (e: Throwable) {
            errors++
        } finally {
            args[0] = null
            ev.recycle()
        }
    }

    companion object {
        const val MAX = 10
        private const val SHIFT = 8 // MotionEvent.ACTION_POINTER_INDEX_SHIFT
    }
}
