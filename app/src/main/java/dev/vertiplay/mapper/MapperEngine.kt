package dev.vertiplay.mapper

import dev.vertiplay.data.Preset
import dev.vertiplay.data.Special
import dev.vertiplay.shizuku.TouchInjector
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

/**
 * Движок маппинга: состояние геймпада -> экранные касания.
 * Все методы process/onKey/onAbs вызываются ТОЛЬКО из потока чтения evdev.
 * В горячем пути нет аллокаций: примитивные массивы, предвыделенные состояния.
 * Типы: см. data.BindType (id): 0 HOLD, 1 TAP, 2 TOGGLE, 3 TURBO, 4 STICK, 5 CAMERA,
 * 6 DPAD, 7 TRIGGER, 8 SWIPE, 9 MACRO, 10 LAYER, 11 SPECIAL.
 */
class MapperEngine(private val touch: TouchInjector, private val host: Host) {

    interface Host {
        fun onSpecial(action: Int)
    }

    private class Cfg(val layouts: Array<LayoutData>, val jitter: Boolean)

    // ---- состояние ввода ----
    private val keyDown = BooleanArray(Codes.MAX_KEY)
    private val axSigned = FloatArray(Codes.MAX_ABS)
    private val axUnit = FloatArray(Codes.MAX_ABS)
    private val axMin = IntArray(Codes.MAX_ABS)
    private val axMax = IntArray(Codes.MAX_ABS)
    private val axMid = FloatArray(Codes.MAX_ABS)
    private val axHalf = FloatArray(Codes.MAX_ABS)
    private val axIsUnit = BooleanArray(Codes.MAX_ABS)

    // ---- конфигурация ----
    private val pending = AtomicReference<Cfg?>(null)
    @Volatile private var pendingEmpty = false
    private var layouts: Array<LayoutData> = arrayOf(LayoutData.EMPTY, LayoutData.EMPTY)
    private var lay: LayoutData = LayoutData.EMPTY
    @Volatile var orientation = 0
    private var curOrientation = 0
    private var curLayer = 0

    // ---- рантайм-состояние привязок ----
    private var st = IntArray(0)
    private var ptr = IntArray(0)
    private var dptr = IntArray(0)
    private var prev = BooleanArray(0)
    private var toggled = BooleanArray(0)
    private var tA = LongArray(0)
    private var lastT = LongArray(0)
    private var fx = FloatArray(0)
    private var fy = FloatArray(0)
    private var mStep = IntArray(0)
    private var mPhase = IntArray(0)
    private var freeMask = ALL_PTRS

    @Volatile var paused = false
    @Volatile private var pausedReq = -1
    @Volatile private var releaseReq = false

    /** Маска нажатых привязок (читается потоком статистики). */
    @Volatile var activeMask = 0L
    @Volatile var ticking = false
    private var maskAcc = 0L
    private var tickAcc = false

    init {
        for (c in 0 until Codes.MAX_ABS) {
            when (c) {
                Codes.ABS_Z, Codes.ABS_RZ, Codes.ABS_GAS, Codes.ABS_BRAKE -> setAxisRange(c, 0, 255)
                Codes.ABS_HAT0X, Codes.ABS_HAT0Y -> setAxisRange(c, -1, 1)
                else -> setAxisRange(c, -32768, 32767)
            }
        }
    }

    // ================= управление (из других потоков) =================

    fun setPreset(p: Preset?) {
        if (p == null) {
            pendingEmpty = true
            pending.set(Cfg(arrayOf(LayoutData.EMPTY, LayoutData.EMPTY), false))
            return
        }
        val cm = p.camMul ?: 1f
        val a = LayoutData.build(p.portrait, cm)
        val b = if (p.landscape.items.isEmpty()) a else LayoutData.build(p.landscape, cm)
        pendingEmpty = false
        pending.set(Cfg(arrayOf(a, b), p.jitter))
    }

    fun requestPaused(p: Boolean) {
        pausedReq = if (p) 1 else 0
    }

    fun requestRelease() {
        releaseReq = true
    }

    /** Применить отложенные команды — вызывается из потока чтения. */
    fun sync() {
        val c = pending.getAndSet(null)
        if (c != null) install(c)
        val pr = pausedReq
        if (pr >= 0) {
            pausedReq = -1
            setPausedInternal(pr == 1)
        }
        if (releaseReq) {
            releaseReq = false
            releaseAllInternal()
        }
        if (orientation != curOrientation) {
            curOrientation = orientation
            releaseAllInternal()
            lay = layouts[curOrientation and 1]
            allocRuntime()
        }
    }

    private fun install(c: Cfg) {
        touch.releaseAll()
        layouts = c.layouts
        touch.jitter = c.jitter
        curOrientation = orientation
        lay = layouts[curOrientation and 1]
        curLayer = 0
        allocRuntime()
    }

    private fun allocRuntime() {
        val n = lay.n
        st = IntArray(n); ptr = IntArray(n) { -1 }; dptr = IntArray(n * 4) { -1 }
        prev = BooleanArray(n); toggled = BooleanArray(n)
        tA = LongArray(n); lastT = LongArray(n)
        fx = FloatArray(n); fy = FloatArray(n)
        mStep = IntArray(n); mPhase = IntArray(n)
        freeMask = ALL_PTRS
        activeMask = 0L
        ticking = false
        clearLive()
    }

    private fun setPausedInternal(p: Boolean) {
        paused = p
        if (p) releaseAllInternal()
    }

    private fun releaseAllInternal() {
        touch.releaseAll()
        for (i in 0 until lay.n) {
            ptr[i] = -1; st[i] = 0; toggled[i] = false; mPhase[i] = 0; mStep[i] = 0
            for (d in 0..3) dptr[i * 4 + d] = -1
        }
        freeMask = ALL_PTRS
        activeMask = 0L
        ticking = false
        clearLive()
    }

    // ================= направления стиков и крестовин для визуализации =================

    private val liveX = FloatArray(LIVE_MAX)
    private val liveY = FloatArray(LIVE_MAX)

    private fun live(i: Int, x: Float, y: Float) {
        if (i < LIVE_MAX) { liveX[i] = x; liveY[i] = y }
    }

    private fun clearLive() {
        liveX.fill(0f); liveY.fill(0f)
    }

    /** Тройки [номер привязки, x, y]: для стика — отклонение −1..1, для крестовины x — биты направлений. */
    fun snapshotLive(): FloatArray {
        var n = 0
        for (i in 0 until LIVE_MAX) if (liveX[i] != 0f || liveY[i] != 0f) n++
        val out = FloatArray(n * 3)
        var o = 0
        for (i in 0 until LIVE_MAX) {
            if (o >= out.size) break
            if (liveX[i] != 0f || liveY[i] != 0f) {
                out[o++] = i.toFloat(); out[o++] = liveX[i]; out[o++] = liveY[i]
            }
        }
        return out
    }

    // ================= диапазоны осей =================

    fun setAxisRange(c: Int, min: Int, max: Int, unit: Boolean = min >= 0 && c != Codes.ABS_HAT0X && c != Codes.ABS_HAT0Y) {
        if (c !in 0 until Codes.MAX_ABS || max <= min) return
        axMin[c] = min; axMax[c] = max
        axMid[c] = (min + max) / 2f
        axHalf[c] = (max - min) / 2f
        axIsUnit[c] = unit
    }

    fun axisIsUnit(c: Int): Boolean = c in 0 until Codes.MAX_ABS && axIsUnit[c]

    /** Нормализованное значение в тысячных: для триггеров 0..1000, для стиков −1000..1000. */
    fun normMilli(c: Int): Int {
        if (c !in 0 until Codes.MAX_ABS) return 0
        return ((if (axIsUnit[c]) axUnit[c] else axSigned[c]) * 1000f).toInt()
    }

    // ================= ввод (горячий путь) =================

    fun onKey(code: Int, down: Boolean) {
        if (code in 0 until Codes.MAX_KEY) keyDown[code] = down
    }

    fun onAbs(code: Int, raw: Int) {
        if (code !in 0 until Codes.MAX_ABS) return
        var s = (raw - axMid[code]) / axHalf[code]
        if (s < -1f) s = -1f else if (s > 1f) s = 1f
        axSigned[code] = s
        var u = (raw - axMin[code]).toFloat() / (axMax[code] - axMin[code]).toFloat()
        if (u < 0f) u = 0f else if (u > 1f) u = 1f
        axUnit[code] = u
    }

    /** Сброс состояния при SYN_DROPPED. */
    fun resetInput() {
        for (i in 0 until Codes.MAX_KEY) keyDown[i] = false
        for (i in 0 until Codes.MAX_ABS) { axSigned[i] = 0f; axUnit[i] = 0f }
    }

    fun pollTimeout(): Int = if (ticking) 6 else -1

    private fun isDown(s: Int): Boolean {
        if (s <= 0) return false
        if (s < Codes.MAX_KEY) return keyDown[s]
        if (s >= Codes.AXIS_POS && s < Codes.AXIS_POS + Codes.MAX_ABS) {
            val c = s - Codes.AXIS_POS
            return (if (axIsUnit[c]) axUnit[c] else axSigned[c]) > 0.5f
        }
        if (s >= Codes.AXIS_NEG && s < Codes.AXIS_NEG + Codes.MAX_ABS) {
            return axSigned[s - Codes.AXIS_NEG] < -0.5f
        }
        return when (s) {
            Codes.HAT_UP -> axSigned[Codes.ABS_HAT0Y] < -0.5f
            Codes.HAT_DOWN -> axSigned[Codes.ABS_HAT0Y] > 0.5f
            Codes.HAT_LEFT -> axSigned[Codes.ABS_HAT0X] < -0.5f
            Codes.HAT_RIGHT -> axSigned[Codes.ABS_HAT0X] > 0.5f
            else -> false
        }
    }

    private fun axisVal(s: Int): Float {
        if (s >= Codes.AXIS_POS && s < Codes.AXIS_POS + Codes.MAX_ABS) return axSigned[s - Codes.AXIS_POS]
        return 0f
    }

    private fun trigVal(s: Int): Float {
        if (s >= Codes.AXIS_POS && s < Codes.AXIS_POS + Codes.MAX_ABS) {
            val c = s - Codes.AXIS_POS
            if (axIsUnit[c]) return axUnit[c]
            val v = axSigned[c]
            return if (v > 0f) v else 0f
        }
        return 0f
    }

    private fun alloc(): Int {
        val m = freeMask
        if (m == 0) return -1
        val id = Integer.numberOfTrailingZeros(m)
        freeMask = m and (1 shl id).inv()
        return id
    }

    private fun free(id: Int) {
        if (id >= 0) freeMask = freeMask or (1 shl id)
    }

    private fun release(i: Int) {
        val id = ptr[i]
        if (id >= 0) {
            touch.up(id); free(id); ptr[i] = -1
        }
    }

    private fun releaseBinding(i: Int) {
        release(i)
        for (d in 0..3) {
            val k = i * 4 + d
            if (dptr[k] >= 0) { touch.up(dptr[k]); free(dptr[k]); dptr[k] = -1 }
        }
        st[i] = 0; toggled[i] = false; mPhase[i] = 0; mStep[i] = 0
        live(i, 0f, 0f)
    }

    private fun shape(m: Float, curve: Int): Float = when (curve) {
        1 -> m * m
        2 -> sqrt(m)
        else -> m
    }

    private fun layerOk(L: LayoutData, i: Int): Boolean = L.layer[i] < 0 || L.layer[i] == curLayer

    /** Обработка пакета (после SYN_REPORT) или тик таймера. */
    fun process(now: Long) {
        val L = lay
        if (L.n == 0) {
            ticking = false
            return
        }
        val W = touch.w.toFloat()
        val H = touch.h.toFloat()
        val S = if (W < H) W else H
        maskAcc = 0L
        tickAcc = false

        var layer = 0
        if (!paused) {
            for (i in 0 until L.n) if (L.type[i] == 10 && isDown(L.src[i])) layer = L.layerTarget[i]
        }
        if (layer != curLayer) {
            curLayer = layer
            for (i in 0 until L.n) if (!layerOk(L, i)) releaseBinding(i)
        }

        for (i in 0 until L.n) {
            val t = L.type[i]
            if (paused) {
                if (t == 11 && L.special[i] == Special.PAUSE) doSpecial(L, i)
                continue
            }
            if (!layerOk(L, i)) continue
            when (t) {
                0 -> doHold(L, i, W, H)
                1 -> doTap(L, i, W, H, now)
                2 -> doToggle(L, i, W, H)
                3 -> doTurbo(L, i, W, H, now)
                4 -> doStick(L, i, W, H, S)
                5 -> doCamera(L, i, W, H, S, now)
                6 -> doDpad(L, i, W, H)
                7 -> doTrigger(L, i, W, H)
                8 -> doSwipe(L, i, W, H, now)
                9 -> doMacro(L, i, W, H, now)
                10 -> if (isDown(L.src[i])) maskAcc = maskAcc or bit(i)
                11 -> doSpecial(L, i)
            }
        }
        touch.flushMove()
        activeMask = maskAcc
        ticking = tickAcc
    }

    private fun bit(i: Int): Long = if (i < 64) 1L shl i else 0L

    private fun doHold(L: LayoutData, i: Int, W: Float, H: Float) {
        val d = isDown(L.src[i])
        if (d && !prev[i]) {
            val id = alloc()
            if (id >= 0) { ptr[i] = id; touch.down(id, L.x[i] * W, L.y[i] * H) }
        } else if (!d && prev[i]) release(i)
        prev[i] = d
        if (d) maskAcc = maskAcc or bit(i)
    }

    private fun doTap(L: LayoutData, i: Int, W: Float, H: Float, now: Long) {
        val d = isDown(L.src[i])
        if (d && !prev[i]) {
            val id = alloc()
            if (id >= 0) {
                ptr[i] = id; touch.down(id, L.x[i] * W, L.y[i] * H)
                st[i] = 1; tA[i] = now + L.dur[i]
            }
        }
        prev[i] = d
        if (st[i] == 1) {
            if (now >= tA[i]) { release(i); st[i] = 0 } else tickAcc = true
            maskAcc = maskAcc or bit(i)
        }
    }

    private fun doToggle(L: LayoutData, i: Int, W: Float, H: Float) {
        val d = isDown(L.src[i])
        if (d && !prev[i]) {
            toggled[i] = !toggled[i]
            if (toggled[i]) {
                val id = alloc()
                if (id >= 0) { ptr[i] = id; touch.down(id, L.x[i] * W, L.y[i] * H) }
            } else release(i)
        }
        prev[i] = d
        if (toggled[i]) maskAcc = maskAcc or bit(i)
    }

    private fun doTurbo(L: LayoutData, i: Int, W: Float, H: Float, now: Long) {
        val d = isDown(L.src[i])
        if (d) {
            val half = (500f / L.hz[i]).toLong().coerceAtLeast(5L)
            when (st[i]) {
                0 -> {
                    val id = alloc()
                    if (id >= 0) {
                        ptr[i] = id; touch.down(id, L.x[i] * W, L.y[i] * H)
                        st[i] = 1; tA[i] = now + half
                    }
                }
                1 -> if (now >= tA[i]) { release(i); st[i] = 2; tA[i] = now + half }
                2 -> if (now >= tA[i]) {
                    val id = alloc()
                    if (id >= 0) {
                        ptr[i] = id; touch.down(id, L.x[i] * W, L.y[i] * H)
                        st[i] = 1; tA[i] = now + half
                    } else tA[i] = now + 2
                }
            }
            tickAcc = true
            maskAcc = maskAcc or bit(i)
        } else if (st[i] != 0) {
            release(i); st[i] = 0
        }
    }

    private fun doStick(L: LayoutData, i: Int, W: Float, H: Float, S: Float) {
        val cx = L.x[i] * W
        val cy = L.y[i] * H
        val rad = L.r[i] * S
        var ax = axisVal(L.src[i])
        var ay = axisVal(L.src2[i])
        if (L.invX[i]) ax = -ax
        if (L.invY[i]) ay = -ay
        val mag = sqrt(ax * ax + ay * ay)
        val dz = L.dead[i]
        if (mag > dz) live(i, ax, ay) else live(i, 0f, 0f)
        if (mag > dz) {
            var m = (mag - dz) / (1f - dz)
            if (m > 1f) m = 1f
            m = shape(m, L.curve[i])
            val k = m / mag
            if (ptr[i] < 0) {
                val id = alloc()
                if (id < 0) return
                ptr[i] = id
                touch.down(id, cx, cy) // палец «ложится» в центр
            }
            touch.move(ptr[i], cx + ax * k * rad, cy + ay * k * rad)
            maskAcc = maskAcc or bit(i)
        } else if (ptr[i] >= 0) {
            if (L.hold[i]) {
                touch.move(ptr[i], cx, cy)
                maskAcc = maskAcc or bit(i)
            } else release(i)
        }
    }

    private fun doCamera(L: LayoutData, i: Int, W: Float, H: Float, S: Float, now: Long) {
        val cx = L.x[i] * W
        val cy = L.y[i] * H
        val rad = L.r[i] * S
        var ax = axisVal(L.src[i])
        var ay = axisVal(L.src2[i])
        if (L.invX[i]) ax = -ax
        if (L.invY[i]) ay = -ay
        val mag = sqrt(ax * ax + ay * ay)
        val dz = L.dead[i]
        if (mag > dz) live(i, ax, ay) else live(i, 0f, 0f)
        if (mag > dz) {
            var m = (mag - dz) / (1f - dz)
            if (m > 1f) m = 1f
            m = shape(m, L.curve[i])
            var dt = 0f
            if (ptr[i] < 0) {
                val id = alloc()
                if (id < 0) return
                ptr[i] = id
                fx[i] = cx; fy[i] = cy
                touch.down(id, cx, cy)
            } else {
                var d = now - lastT[i]
                if (d > 40L) d = 40L
                if (d < 0L) d = 0L
                dt = d.toFloat()
            }
            lastT[i] = now
            val gain = (1f + L.accel[i] * m) * m * S * 1.2f * dt / 1000f / mag
            fx[i] += ax * gain * L.sensX[i]
            fy[i] += ay * gain * L.sensY[i]
            val dx = fx[i] - cx
            val dy = fy[i] - cy
            if (dx * dx + dy * dy > rad * rad) {
                // Перезахват: палец незаметно поднимается и ставится в центр зоны
                val id = ptr[i]
                touch.up(id)
                touch.down(id, cx, cy)
                fx[i] = cx; fy[i] = cy
            } else {
                touch.move(ptr[i], fx[i], fy[i])
            }
            tickAcc = true
            maskAcc = maskAcc or bit(i)
        } else if (ptr[i] >= 0) {
            release(i)
        }
    }

    private fun dpadKey(L: LayoutData, i: Int, d: Int): Int =
        when (d) { 0 -> L.src[i]; 1 -> L.src2[i]; 2 -> L.src3[i]; else -> L.src4[i] }

    /**
     * D-pad. Каждое из 4 направлений обрабатывается независимо, поэтому одновременное нажатие двух направлений
     * (диагональ) работает в обоих режимах:
     *  режим 0 — «кнопки»: у каждого направления свой палец в своей точке (вверх+вправо = два касания);
     *  режим 1 — «джойстик»: один палец, смещение от центра = сумма смещений нажатых направлений
     *            (вверх+вправо = палец уходит по диагонали). Нужен играм с одним виртуальным джойстиком.
     */
    private fun doDpad(L: LayoutData, i: Int, W: Float, H: Float) {
        if (L.dpadMode[i] == 1) { doDpadStick(L, i, W, H); return }
        val was = st[i]
        var nb = 0
        for (d in 0..3) {
            val down = isDown(dpadKey(L, i, d))
            val wasDown = ((was shr d) and 1) == 1
            val k = i * 4 + d
            if (down && !wasDown) {
                val id = alloc()
                if (id >= 0) {
                    dptr[k] = id
                    touch.down(id, L.dpad[i * 8 + d * 2] * W, L.dpad[i * 8 + d * 2 + 1] * H)
                    nb = nb or (1 shl d)
                }
                // нет свободного указателя — направление будет повторно обработано в следующем пакете
            } else if (!down && wasDown) {
                if (dptr[k] >= 0) { touch.up(dptr[k]); free(dptr[k]); dptr[k] = -1 }
            } else if (down) {
                nb = nb or (1 shl d)
            }
        }
        st[i] = nb
        live(i, nb.toFloat(), 0f)
        if (nb != 0) maskAcc = maskAcc or bit(i)
    }

    private fun doDpadStick(L: LayoutData, i: Int, W: Float, H: Float) {
        val o = i * 8
        // центр = среднее четырёх точек (для стандартной «крестовины» это её середина)
        val cx = (L.dpad[o] + L.dpad[o + 2] + L.dpad[o + 4] + L.dpad[o + 6]) / 4f
        val cy = (L.dpad[o + 1] + L.dpad[o + 3] + L.dpad[o + 5] + L.dpad[o + 7]) / 4f
        var tx = cx
        var ty = cy
        var nb = 0
        for (d in 0..3) {
            if (isDown(dpadKey(L, i, d))) {
                nb = nb or (1 shl d)
                tx += L.dpad[o + d * 2] - cx
                ty += L.dpad[o + d * 2 + 1] - cy
            }
        }
        val k = i * 4
        live(i, nb.toFloat(), 0f)
        if (nb != 0) {
            if (dptr[k] < 0) {
                val id = alloc()
                if (id < 0) return
                dptr[k] = id
                touch.down(id, tx * W, ty * H)
            } else if (nb != st[i]) {
                touch.move(dptr[k], tx * W, ty * H)
            }
            st[i] = nb
            maskAcc = maskAcc or bit(i)
        } else {
            if (dptr[k] >= 0) { touch.up(dptr[k]); free(dptr[k]); dptr[k] = -1 }
            st[i] = 0
        }
    }

    private fun doTrigger(L: LayoutData, i: Int, W: Float, H: Float) {
        val s = L.src[i]
        val pressed = if (s in 1 until Codes.MAX_KEY) keyDown[s] else {
            val v = trigVal(s)
            if (st[i] == 1) v > L.thr[i] - 0.1f else v > L.thr[i]
        }
        if (pressed && st[i] == 0) {
            val id = alloc()
            if (id >= 0) { ptr[i] = id; touch.down(id, L.x[i] * W, L.y[i] * H); st[i] = 1 }
        } else if (!pressed && st[i] == 1) {
            release(i); st[i] = 0
        }
        if (st[i] == 1) maskAcc = maskAcc or bit(i)
    }

    private fun doSwipe(L: LayoutData, i: Int, W: Float, H: Float, now: Long) {
        val d = isDown(L.src[i])
        if (d && !prev[i] && st[i] == 0) {
            val id = alloc()
            if (id >= 0) {
                ptr[i] = id; touch.down(id, L.x[i] * W, L.y[i] * H)
                st[i] = 1; tA[i] = now
            }
        }
        prev[i] = d
        if (st[i] == 1) {
            val f = (now - tA[i]).toFloat() / L.dur[i]
            if (f >= 1f) {
                touch.move(ptr[i], L.x2[i] * W, L.y2[i] * H)
                touch.flushMove()
                release(i); st[i] = 0
            } else {
                touch.move(ptr[i], (L.x[i] + (L.x2[i] - L.x[i]) * f) * W, (L.y[i] + (L.y2[i] - L.y[i]) * f) * H)
                tickAcc = true
            }
            maskAcc = maskAcc or bit(i)
        }
    }

    private fun doMacro(L: LayoutData, i: Int, W: Float, H: Float, now: Long) {
        val d = isDown(L.src[i])
        val m = L.macro[i]
        if (d && !prev[i] && m != null) {
            if (st[i] != 0) { // повторное нажатие — стоп
                release(i); st[i] = 0; mPhase[i] = 0
            } else {
                st[i] = 1; mStep[i] = 0; mPhase[i] = 0
            }
        }
        prev[i] = d
        if (st[i] == 0 || m == null) return
        tickAcc = true
        maskAcc = maskAcc or bit(i)
        var guard = 0
        while (guard++ < 8) {
            val s = mStep[i] * 6
            if (s >= m.size) {
                if (L.loop[i]) { mStep[i] = 0; mPhase[i] = 0; return } else { st[i] = 0; mPhase[i] = 0; return }
            }
            val op = m[s].toInt()
            val dur = m[s + 5].toLong()
            if (mPhase[i] == 0) {
                tA[i] = now
                if (op != 1) {
                    val id = alloc()
                    if (id >= 0) { ptr[i] = id; touch.down(id, m[s + 1] * W, m[s + 2] * H) }
                }
                mPhase[i] = 1
            }
            val el = now - tA[i]
            if (op == 2 && ptr[i] >= 0) {
                val f = if (el >= dur) 1f else el.toFloat() / dur
                touch.move(ptr[i], (m[s + 1] + (m[s + 3] - m[s + 1]) * f) * W, (m[s + 2] + (m[s + 4] - m[s + 2]) * f) * H)
            }
            if (el >= dur) {
                release(i); mPhase[i] = 0; mStep[i]++
                if (dur > 1L) return // следующий шаг — на следующем тике
            } else return
        }
    }

    private fun doSpecial(L: LayoutData, i: Int) {
        val d = isDown(L.src[i])
        if (d && !prev[i]) host.onSpecial(L.special[i])
        prev[i] = d
        if (d) maskAcc = maskAcc or bit(i)
    }
}

/** Указатели 0..6 — маппер геймпада; 7–8 — мост настоящих касаний; 9 — пробное нажатие. */
private const val ALL_PTRS = 0x7F
private const val LIVE_MAX = 64
