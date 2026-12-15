package dev.vertiplay.shizuku

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.FileDescriptor

/**
 * Пересчёт НАСТОЯЩИХ касаний пальцем, когда картинка прижата к верху (см. [DisplayShifter]).
 *
 * Проблема: после `wm size` система считает кадр отцентрированным и сдвигает сенсор на (physH − H')/2 px,
 * поэтому верхняя полоса экрана «мёртвая», а остальные касания попадают выше, чем палец.
 * Мы не можем изменить вьюпорт ввода, поэтому:
 *  1) «захватываем» тачскрин (EVIOCGRAB) — система перестаёт видеть сырые касания;
 *  2) читаем те же события evdev (мультитач протокол B);
 *  3) переводим координаты панели в пиксели физического экрана и инжектируем касания через [TouchInjector]
 *     в координатах логического дисплея (картинка прижата к верху, значит y совпадает с физическим).
 * Касания ниже видимой области (там контроллер) отбрасываются.
 *
 * Если захват невозможен (SELinux/ядро) — [start] вернёт ошибку, а вызывающий код вернёт картинку по центру,
 * чтобы сенсор не остался со сдвигом.
 *
 * Идентификаторы указателей: BASE_ID.. (2 пальца) — остальные зарезервированы маппером геймпада.
 */
class TouchBridge(private val touch: TouchInjector) {
    @Volatile private var running = false
    @Volatile var visH = 0                 // высота видимой области, px (H')
    @Volatile var lastError = ""
        private set
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    private class Axis(var min: Int = 0, var max: Int = 0) {
        val ok: Boolean get() = max > min
    }

    /** Возвращает null, если мост запущен, иначе текст причины. Блокирует на сотни миллисекунд. */
    fun start(physW: Int, physH: Int, visibleH: Int): String? {
        stop()
        visH = visibleH
        if (physW <= 0 || physH <= 0) return fail("нет размера экрана")
        var found: InputDevices.Dev? = null
        try {
            found = InputDevices.scan().firstOrNull { it.isTouchscreen && it.hasAbs(ABS_MT_X) && it.hasAbs(ABS_MT_Y) }
        } catch (_: Throwable) { }
        val dev = found ?: return fail("тачскрин не найден")

        val ax = Axis(); val ay = Axis()
        try {
            val r = Shell.run("getevent -lp ${dev.path}", 3000)
            val re = Regex("(ABS_MT_POSITION_[XY])\\s*:\\s*value\\s+(-?\\d+),\\s*min\\s+(-?\\d+),\\s*max\\s+(-?\\d+)")
            for (m in re.findAll(r.out)) {
                val a = if (m.groupValues[1].endsWith("X")) ax else ay
                a.min = m.groupValues[3].toInt(); a.max = m.groupValues[4].toInt()
            }
        } catch (_: Throwable) { }
        if (!ax.ok || !ay.ok) return fail("диапазон осей тачскрина неизвестен")

        val fd = try {
            Os.open(dev.path, OsConstants.O_RDONLY or OsConstants.O_CLOEXEC, 0)
        } catch (e: ErrnoException) {
            return fail("open ${dev.path}: ${OsConstants.errnoName(e.errno)}")
        }
        val g = grab(fd)
        if (g != null) {
            try { Os.close(fd) } catch (_: Throwable) { }
            return fail("EVIOCGRAB: $g")
        }

        running = true
        lastError = ""
        val t = Thread({ loop(fd, ax, ay, physW, physH) }, "vp-touchbridge")
        t.isDaemon = true
        thread = t
        t.start()
        Log.i(TAG, "мост касаний: ${dev.name} ${dev.path}")
        return null
    }

    fun stop() {
        running = false
        val t = thread
        thread = null
        if (t != null) {
            try { t.join(800) } catch (_: InterruptedException) { }
        }
    }

    private fun fail(m: String): String {
        lastError = m
        Log.w(TAG, m)
        return m
    }

    /** EVIOCGRAB через скрытый libcore.io.Os.ioctlInt (в Android разные сигнатуры). null — успех. */
    private fun grab(fd: FileDescriptor): String? {
        return try {
            val os = Class.forName("libcore.io.Libcore").getField("os").get(null)
            val iface = Class.forName("libcore.io.Os")
            var last = "ioctlInt не найден"
            for (m in iface.methods) {
                if (m.name != "ioctlInt") continue
                try {
                    when (m.parameterTypes.size) {
                        2 -> m.invoke(os, fd, EVIOCGRAB)
                        3 -> {
                            val ref = m.parameterTypes[2].getConstructor(Int::class.javaPrimitiveType).newInstance(1)
                            m.invoke(os, fd, EVIOCGRAB, ref)
                        }
                        else -> continue
                    }
                    return null
                } catch (e: Throwable) {
                    val c = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
                    last = "${c.javaClass.simpleName}: ${c.message}"
                }
            }
            last
        } catch (e: Throwable) {
            "${e.javaClass.simpleName}: ${e.message}"
        }
    }

    private fun loop(fd: FileDescriptor, ax: Axis, ay: Axis, physW: Int, physH: Int) {
        val is64 = android.os.Process.is64Bit()
        val evSize = if (is64) 24 else 16
        val typeOff = if (is64) 16 else 8
        val buf = ByteArray(evSize * 64)
        val pfd = StructPollfd()
        pfd.fd = fd; pfd.events = OsConstants.POLLIN.toShort()

        val rx = IntArray(SLOTS); val ry = IntArray(SLOTS)
        val down = BooleanArray(SLOTS)       // палец лежит в видимой области и инжектируется
        val ignored = BooleanArray(SLOTS)    // палец начался в закрытой области — игнорируем до отрыва
        val pendUp = BooleanArray(SLOTS); val pendDown = BooleanArray(SLOTS); val moved = BooleanArray(SLOTS)
        var slot = 0

        try {
            while (running) {
                pfd.revents = 0
                val r = Os.poll(arrayOf(pfd), 300)
                if (!running) break
                if (r <= 0) continue
                val rv = pfd.revents.toInt()
                if ((rv and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL)) != 0) break
                val n = Os.read(fd, buf, 0, buf.size)
                if (n <= 0) break
                var o = 0
                while (o + evSize <= n) {
                    val p = o + typeOff
                    val type = (buf[p].toInt() and 0xff) or ((buf[p + 1].toInt() and 0xff) shl 8)
                    val code = (buf[p + 2].toInt() and 0xff) or ((buf[p + 3].toInt() and 0xff) shl 8)
                    val value = (buf[p + 4].toInt() and 0xff) or ((buf[p + 5].toInt() and 0xff) shl 8) or
                        ((buf[p + 6].toInt() and 0xff) shl 16) or ((buf[p + 7].toInt() and 0xff) shl 24)
                    o += evSize
                    if (type == EV_ABS) {
                        when (code) {
                            ABS_MT_SLOT -> slot = value
                            ABS_MT_TRACKING_ID -> if (slot in 0 until SLOTS) {
                                if (value < 0) pendUp[slot] = true else { pendDown[slot] = true; pendUp[slot] = false }
                            }
                            ABS_MT_X -> if (slot in 0 until SLOTS) { rx[slot] = value; moved[slot] = true }
                            ABS_MT_Y -> if (slot in 0 until SLOTS) { ry[slot] = value; moved[slot] = true }
                        }
                    } else if (type == EV_SYN) {
                        if (code == SYN_DROPPED) {
                            for (s in 0 until SLOTS) { if (down[s]) touch.up(BASE_ID + s); down[s] = false; ignored[s] = false }
                        } else if (code == SYN_REPORT) {
                            val vis = visH
                            var any = false
                            for (s in 0 until INJECT) {
                                if (pendUp[s]) {
                                    if (down[s]) { touch.up(BASE_ID + s); down[s] = false }
                                    ignored[s] = false
                                    pendUp[s] = false; pendDown[s] = false; moved[s] = false
                                    continue
                                }
                                if (!pendDown[s] && !moved[s]) continue
                                val px = (rx[s] - ax.min).toFloat() * physW / (ax.max - ax.min)
                                val py = (ry[s] - ay.min).toFloat() * physH / (ay.max - ay.min)
                                if (pendDown[s]) {
                                    if (py < vis) { touch.down(BASE_ID + s, px, py); down[s] = true } else ignored[s] = true
                                } else if (down[s]) {
                                    touch.move(BASE_ID + s, px, py); any = true
                                }
                                pendDown[s] = false; moved[s] = false
                            }
                            if (any) touch.flushMove()
                        }
                    }
                }
            }
        } catch (e: ErrnoException) {
            // устройство исчезло / fd закрыт
        } catch (e: Throwable) {
            Log.w(TAG, "loop: ${e.message}")
        } finally {
            for (s in 0 until SLOTS) if (down[s]) touch.up(BASE_ID + s)
            try { Os.close(fd) } catch (_: Throwable) { }   // закрытие fd снимает захват
            running = false
        }
    }

    companion object {
        private const val TAG = "VertiPlayBridge"
        const val BASE_ID = 7
        private const val INJECT = 2
        private const val SLOTS = 10
        private const val EV_SYN = 0
        private const val EV_ABS = 3
        private const val SYN_REPORT = 0
        private const val SYN_DROPPED = 3
        private const val ABS_MT_SLOT = 0x2f
        private const val ABS_MT_TRACKING_ID = 0x39
        private const val ABS_MT_X = 0x35
        private const val ABS_MT_Y = 0x36
        private const val EVIOCGRAB = 0x40044590
    }
}
