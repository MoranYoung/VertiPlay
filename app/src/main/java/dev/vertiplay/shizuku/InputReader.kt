package dev.vertiplay.shizuku

import android.os.FileObserver
import android.os.Process
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import dev.vertiplay.diag.LatencyStats
import dev.vertiplay.mapper.Codes
import dev.vertiplay.mapper.MapperEngine
import java.io.File
import java.io.FileDescriptor
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Поток чтения evdev: блокирующий poll+read -> маппинг -> передача касаний в ОДНОМ потоке.
 * Приоритет URGENT_DISPLAY. Одно касание (MOVE) на SYN_REPORT.
 *
 * Пока маппер активен (пресет игры включён, не пауза), геймпад захватывается эксклюзивно (EVIOCGRAB):
 * система и игра не получают те же нажатия параллельно (иначе «B» срабатывает как системное «Назад»).
 * Захват снимается на паузе, при выходе из игры и при остановке сервиса.
 *
 * Если /dev/input недоступен — режим совместимости через «getevent -q» (захват там невозможен).
 */
class InputReader(
    private val engine: MapperEngine,
    private val touch: TouchInjector,
    private val stats: LatencyStats,
    private val sink: Sink
) : Thread("vp-input") {

    interface Sink {
        fun gamepad(connected: Boolean, name: String, compat: Boolean)
        fun raw(data: IntArray)
        fun error(msg: String)
        /** JSON-массив найденных системой геймпадов (даже когда игра не запущена). */
        fun pads(json: String)
    }

    @Volatile var wanted: Boolean = false
        private set
    @Volatile var monitor = false
    @Volatile var suppress = false
    @Volatile var selectedPath = ""
    /** Имя геймпада из пресета (подсказка для автоподбора; номер eventN при переподключении меняется). */
    @Volatile var preferName = ""
    /** Глобальная настройка: блокировать системную обработку кнопок, пока работает маппер. */
    @Volatile var grabEnabled = true
    @Volatile var running = true
    @Volatile var packets = 0L
    @Volatile var dropped = 0L
    @Volatile var currentName = ""
    @Volatile var compat = false
    /** Геймпад сейчас захвачен эксклюзивно (для диагностики). */
    @Volatile var grabbed = false
        private set
    /** Клиент подключён: периодически сообщаем о найденных геймпадах, даже когда игра не запущена. */
    @Volatile var presence = false
        private set
    @Volatile private var selVersion = 0
    private var lastPads = ""
    private var lastErr = ""

    private val lock = ReentrantLock()
    private val wakeCond = lock.newCondition()
    private var wakeR: FileDescriptor? = null
    private var wakeW: FileDescriptor? = null
    @Volatile private var compatProc: java.lang.Process? = null
    private val is64 = Process.is64Bit()
    private val evSize = if (is64) 24 else 16
    private val typeOff = if (is64) 16 else 8
    private val buf = ByteArray(24 * 64)
    private val rawBuf = IntArray(4 * 128)
    private var rawN = 0
    /** Ось устройства -> ось единой раскладки, см. [AxisLayout]. */
    private var axisMap = IntArray(Codes.MAX_ABS) { it }
    private val polls = arrayOf(StructPollfd(), StructPollfd())
    private var observer: FileObserver? = null
    /** Сессия перезапущена только ради смены режима захвата: не показывать «отключён/подключён». */
    private var regrab = false

    fun setWanted(w: Boolean) {
        wanted = w
        wake()
    }

    fun setPresence(on: Boolean) {
        presence = on
        if (!on) lastPads = ""
        wake()
    }

    private fun reportOnce(msg: String) {
        if (msg == lastErr) return
        lastErr = msg
        sink.error(msg)
    }

    private fun publishPads(list: List<InputDevices.Dev>) {
        val json = InputDevices.toJson(InputDevices.candidates(list))
        if (json != lastPads) {
            lastPads = json
            sink.pads(json)
        }
    }

    fun setSelected(path: String) {
        selectedPath = path
        selVersion++
        wake()
    }

    fun wake() {
        lock.withLock { wakeCond.signalAll() }
        try { compatProc?.destroy() } catch (_: Throwable) { }
        try {
            val w = wakeW
            if (w != null) Os.write(w, byteArrayOf(1), 0, 1)
        } catch (_: Throwable) { }
    }

    fun shutdown() {
        running = false
        wake()
    }

    private fun shouldRun() = running && (wanted || monitor)

    /** Нужен ли эксклюзивный захват: маппер реально управляет игрой (не пауза, не тест-монитор). */
    private fun wantGrab() = grabEnabled && wanted && !suppress && !engine.paused

    override fun run() {
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY) } catch (_: Throwable) { }
        try {
            val p = Os.pipe()
            wakeR = p[0]; wakeW = p[1]
        } catch (e: Throwable) {
            sink.error("pipe: ${e.message}")
        }
        try {
            val mask = FileObserver.CREATE or FileObserver.DELETE
            observer = object : FileObserver(File("/dev/input"), mask) {
                override fun onEvent(event: Int, path: String?) { wake() }
            }.also { it.startWatching() }
        } catch (_: Throwable) { }

        while (running) {
            engine.sync()
            if (!shouldRun()) {
                regrab = false
                if (presence) {
                    try { publishPads(InputDevices.scan()) } catch (_: Throwable) { }
                    waitLock(2000)
                } else {
                    waitLock(0)
                }
                continue
            }
            val all = try { InputDevices.scan() } catch (_: Throwable) { emptyList() }
            if (presence) publishPads(all)
            val dev = InputDevices.pick(all, selectedPath, preferName)
            if (dev == null) {
                regrab = false
                waitLock(1000) // периодический rescan раз в секунду
                continue
            }
            var ok = false
            try {
                ok = session(dev)
            } catch (e: Throwable) {
                reportOnce("input: ${e.javaClass.simpleName}: ${e.message}")
            }
            // Пауза между сессиями: защита от «горячего» цикла (устройство отключилось/нет доступа).
            // Перезапуск ради смены захвата — без паузы, чтобы не терять нажатия.
            waitLock(if (regrab) 0 else if (ok) 400 else 3000)
        }
        observer?.stopWatching()
    }

    private fun waitLock(ms: Long) {
        lock.withLock {
            if (running && (ms > 0 || !shouldRun())) {
                try {
                    if (ms > 0) wakeCond.await(ms, TimeUnit.MILLISECONDS) else wakeCond.await()
                } catch (_: InterruptedException) { }
            }
        }
    }

    private fun drainWake() {
        val r = wakeR ?: return
        try {
            val tmp = ByteArray(32)
            val p = StructPollfd()
            p.fd = r; p.events = OsConstants.POLLIN.toShort()
            while (true) {
                p.revents = 0
                if (Os.poll(arrayOf(p), 0) <= 0 || p.revents.toInt() == 0) break
                Os.read(r, tmp, 0, tmp.size)
            }
        } catch (_: Throwable) { }
    }

    /** Возвращает true, если сессия реально работала (после неё достаточно короткой паузы). */
    private fun session(dev: InputDevices.Dev): Boolean {
        var fd: FileDescriptor? = null
        var openErr = ""
        try {
            fd = Os.open(dev.path, OsConstants.O_RDONLY or OsConstants.O_CLOEXEC, 0)
        } catch (e: ErrnoException) {
            openErr = OsConstants.errnoName(e.errno) ?: ("errno " + e.errno)
            Log.w("VertiPlay", "open ${dev.path}: ${e.message} — режим совместимости")
        }
        engine.resetInput()
        currentName = dev.name
        val ver = selVersion
        if (fd == null) {
            compat = true
            if (lastErr.isEmpty()) {
                val why = Shell.run("id; ls -lZ ${dev.path} 2>&1", 2000).out.trim().replace('\n', ' ')
                reportOnce("Нет прямого доступа к ${dev.path} ($openErr). $why. Пробую режим совместимости (getevent)")
            }
            return try { compatSession(dev, ver) } finally { touch.releaseAll() }
        }
        loadRanges(dev.path)
        lastErr = ""
        compat = false
        drainWake()
        // Эксклюзивный захват: система не увидит те же нажатия (B -> «Назад» и т.п.)
        val grabTarget = wantGrab()
        grabbed = false
        if (grabTarget) {
            val err = Evdev.grab(fd)
            if (err == null) {
                grabbed = true
            } else {
                reportOnce("Не удалось захватить ${dev.path} ($err): система будет получать кнопки параллельно с маппером")
            }
        }
        val quiet = regrab
        regrab = false
        if (!quiet) sink.gamepad(true, dev.name, false)
        polls[0].fd = fd; polls[0].events = OsConstants.POLLIN.toShort()
        polls[1].fd = wakeR; polls[1].events = OsConstants.POLLIN.toShort()
        try {
            while (shouldRun() && ver == selVersion) {
                engine.sync()
                // Пауза/выход из игры/смена настройки: переоткрываем устройство (закрытие fd снимает захват)
                if (wantGrab() != grabTarget) { regrab = true; break }
                polls[0].revents = 0; polls[1].revents = 0
                val r = Os.poll(polls, engine.pollTimeout())
                if (!shouldRun() || ver != selVersion) break
                if (r < 0) break
                if (r == 0) { // таймер: турбо/камера/макросы
                    if (!suppress) engine.process(SystemClock.uptimeMillis())
                    continue
                }
                if (polls[1].revents.toInt() != 0) { drainWake(); continue }
                val rv = polls[0].revents.toInt()
                if ((rv and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL)) != 0) break
                if ((rv and OsConstants.POLLIN) != 0) {
                    val n = Os.read(fd, buf, 0, buf.size)
                    val t0 = System.nanoTime()
                    if (n <= 0) break
                    parse(n, t0)
                }
            }
        } catch (_: ErrnoException) {
            // устройство отключено (ENODEV) — выходим к повторному поиску
            regrab = false
        } finally {
            try { Os.close(fd) } catch (_: Throwable) { } // закрытие снимает захват
            grabbed = false
            touch.releaseAll()
            if (!regrab) sink.gamepad(false, dev.name, false)
        }
        return true
    }

    /** Разбор блока событий. Горячий путь: без аллокаций. */
    private fun parse(n: Int, t0: Long) {
        var o = 0
        while (o + evSize <= n) {
            val p = o + typeOff
            val type = (buf[p].toInt() and 0xff) or ((buf[p + 1].toInt() and 0xff) shl 8)
            val code = (buf[p + 2].toInt() and 0xff) or ((buf[p + 3].toInt() and 0xff) shl 8)
            val value = (buf[p + 4].toInt() and 0xff) or ((buf[p + 5].toInt() and 0xff) shl 8) or
                ((buf[p + 6].toInt() and 0xff) shl 16) or ((buf[p + 7].toInt() and 0xff) shl 24)
            o += evSize
            handle(type, code, value, t0)
        }
    }

    private fun handle(type: Int, rawCode: Int, value: Int, t0: Long) {
        var code = rawCode
        if (type == EV_ABS) {
            // приводим оси устройства к единой раскладке (правый стик RX/RY, триггеры Z/RZ)
            if (code in 0 until Codes.MAX_ABS) code = axisMap[code]
            if (code < 0) return
            engine.onAbs(code, value)
        }
        when (type) {
            EV_KEY -> if (value != 2) engine.onKey(code, value != 0)
            EV_SYN -> {
                if (code == SYN_REPORT) {
                    if (!suppress) engine.process(SystemClock.uptimeMillis())
                    stats.record((System.nanoTime() - t0) / 1000L)
                    packets++
                    if (monitor && rawN > 0) flushRaw()
                } else if (code == SYN_DROPPED) {
                    dropped++
                    touch.releaseAll()
                    engine.resetInput()
                }
                return
            }
        }
        if (monitor && rawN + 4 <= rawBuf.size) {
            rawBuf[rawN++] = type; rawBuf[rawN++] = code; rawBuf[rawN++] = value
            rawBuf[rawN++] = if (type == EV_ABS) engine.normMilli(code) else 0
        }
    }

    private fun flushRaw() {
        val out = rawBuf.copyOf(rawN)
        rawN = 0
        sink.raw(out)
    }

    /** Диапазоны осей: «getevent -lp» (EVIOCGABS без NDK недоступен). */
    private fun loadRanges(path: String) {
        axisMap = IntArray(Codes.MAX_ABS) { it }
        try {
            val r = Shell.run("getevent -lp $path", 3000)
            val re = Regex("(ABS_\\w+)\\s*:\\s*value\\s+(-?\\d+),\\s*min\\s+(-?\\d+),\\s*max\\s+(-?\\d+)")
            val axes = HashMap<Int, AxisLayout.Range>()
            for (m in re.findAll(r.out)) {
                val c = absCode(m.groupValues[1])
                if (c >= 0) axes[c] = AxisLayout.Range(m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[2].toInt())
            }
            axisMap = AxisLayout.remap(axes)
            for ((c, range) in axes) {
                val to = axisMap[c]
                if (to >= 0) engine.setAxisRange(to, range.min, range.max, AxisLayout.isUnit(to, range.min))
            }
        } catch (_: Throwable) {
            Hidden.note("getevent -lp")
        }
    }

    private fun absCode(n: String): Int = when (n) {
        "ABS_X" -> 0; "ABS_Y" -> 1; "ABS_Z" -> 2; "ABS_RX" -> 3; "ABS_RY" -> 4; "ABS_RZ" -> 5
        "ABS_THROTTLE" -> 6; "ABS_RUDDER" -> 7; "ABS_WHEEL" -> 8; "ABS_GAS" -> 9; "ABS_BRAKE" -> 10
        "ABS_HAT0X" -> 16; "ABS_HAT0Y" -> 17; "ABS_HAT1X" -> 18; "ABS_HAT1Y" -> 19
        else -> -1
    }

    /** Режим совместимости: поток вывода getevent -q для устройства, строки вида «0001 0130 00000001». */
    private fun compatSession(dev: InputDevices.Dev, ver: Int): Boolean {
        val proc = ProcessBuilder("getevent", "-q", dev.path).redirectErrorStream(true).start()
        compatProc = proc
        var reported = false
        try {
            try { sleep(300) } catch (_: InterruptedException) { }
            if (!proc.isAlive) {
                // getevent сразу завершился — обычно «could not open» / Permission denied
                val msg = try { proc.inputStream.bufferedReader().readText().trim() } catch (_: Throwable) { "" }
                reportOnce("getevent ${dev.path}: ${msg.ifEmpty { "завершился с кодом " + proc.exitValue() }}")
                return false
            }
            lastErr = ""
            loadRanges(dev.path)
            sink.gamepad(true, dev.name, true)
            reported = true
            proc.inputStream.bufferedReader().use { r ->
                while (shouldRun() && ver == selVersion) {
                    val line = r.readLine() ?: break
                    val p = line.trim().split(Regex("\\s+"))
                    if (p.size < 3) continue
                    val type = p[0].toIntOrNull(16) ?: continue
                    val code = p[1].toIntOrNull(16) ?: continue
                    val value = java.lang.Long.parseLong(p[2], 16).toInt()
                    handle(type, code, value, System.nanoTime())
                }
            }
        } catch (_: Throwable) {
            // процесс уничтожен
        } finally {
            compatProc = null
            try { proc.destroy() } catch (_: Throwable) { }
            if (reported) sink.gamepad(false, dev.name, true)
        }
        return reported
    }

    companion object {
        const val EV_SYN = 0
        const val EV_KEY = 1
        const val EV_ABS = 3
        const val SYN_REPORT = 0
        const val SYN_DROPPED = 3
    }
}
