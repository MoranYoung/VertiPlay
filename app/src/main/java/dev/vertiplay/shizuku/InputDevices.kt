package dev.vertiplay.shizuku

import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.BitSet

/**
 * Разбор /proc/bus/input/devices (с запасным вариантом через «getevent -pl») и выбор геймпада.
 *
 * Работает с любыми Bluetooth/USB-геймпадами: GameSir (Taco, X2, G8…), Xbox, DualShock/DualSense,
 * 8BitDo, Razer Kishi, Flydigi, iPega, MOGA и т.п. Признак геймпада — не конкретное имя, а набор
 * кнопок BTN_GAMEPAD (0x130…), BTN_JOYSTICK (0x120…) или BTN_TRIGGER_HAPPY (0x2c0…) плюс оси/крестовина.
 */
object InputDevices {
    private const val BTN_JOYSTICK = 0x120
    private const val BTN_THUMBR = 0x13e
    private const val BTN_TRIGGER_HAPPY = 0x2c0
    private const val BTN_DPAD_UP = 0x220
    private const val ABS_MT_POSITION_X = 0x35
    private const val INPUT_PROP_DIRECT = 1

    private val NAME_HINTS = arrayOf(
        "gamesir", "taco", "gamepad", "controller", "joystick", "xbox", "dualshock", "dualsense",
        "wireless controller", "pro controller", "8bitdo", "razer", "kishi", "backbone", "flydigi",
        "ipega", "moga", "steelseries", "stratus", "nimbus", "shield", "gamevice", "joy-con", "x-box"
    )

    class Dev(val path: String, val name: String, val vid: String, val pid: String, val bus: String = "") {
        val keys = BitSet()
        val abs = BitSet()
        var props = 0L
        var rel = false
        var readable = false
        var openErr = ""

        fun hasKey(code: Int) = keys.get(code)
        fun hasAbs(code: Int) = abs.get(code)

        /** Количество «геймпадных» кнопок во всех стандартных диапазонах. */
        val padKeys: Int
            get() = keys.get(BTN_JOYSTICK, BTN_THUMBR + 1).cardinality() +
                keys.get(BTN_TRIGGER_HAPPY, BTN_TRIGGER_HAPPY + 40).cardinality() +
                keys.get(BTN_DPAD_UP, BTN_DPAD_UP + 4).cardinality()

        val isTouchscreen: Boolean
            get() = (props and (1L shl INPUT_PROP_DIRECT)) != 0L ||
                (abs.get(ABS_MT_POSITION_X) && abs.get(ABS_MT_POSITION_X + 1))

        private val hasStick: Boolean
            get() = abs.get(0) || abs.get(1) || abs.get(3) || abs.get(4) || abs.get(16) || abs.get(17)

        val nameHint: Boolean
            get() {
                val n = name.lowercase()
                return NAME_HINTS.any { n.contains(it) }
            }

        val isGamepad: Boolean
            get() {
                if (isTouchscreen || rel) return false
                val k = padKeys
                return k >= 4 || (k >= 1 && hasStick)
            }

        fun keyCount(): Int = keys.cardinality()
        fun absCount(): Int = abs.cardinality()

        /** Чем больше — тем вероятнее, что это нужный геймпад. */
        fun score(): Int {
            var s = 0
            if (isGamepad) s += 10
            if (nameHint) s += 20
            val n = name.lowercase()
            if (n.contains("gamesir") || n.contains("taco")) s += 100
            if (readable) s += 200
            if (bus == "0005") s += 5
            s += minOf(padKeys, 20)
            return s
        }

        fun toJson(): JSONObject = JSONObject()
            .put("path", path).put("name", name).put("vid", vid).put("pid", pid).put("bus", bus)
            .put("gamepad", isGamepad).put("readable", readable).put("err", openErr)
            .put("keys", keyCount()).put("axes", absCount())
    }

    private fun wordBits(words: List<String>): Int = when {
        words.size > 1 -> if (words[1].length > 8) 64 else 32
        words.isNotEmpty() && words[0].length > 8 -> 64
        else -> if (Process.is64Bit()) 64 else 32
    }

    /** Строка вида «7cdb000000000000 0 0 ...» (старшее слово первым) -> набор битов. */
    private fun parseBits(line: String, into: BitSet) {
        val words = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return
        val wb = wordBits(words)
        for (i in words.indices) {
            val w = try { java.lang.Long.parseUnsignedLong(words[i], 16) } catch (_: Exception) { continue }
            if (w == 0L) continue
            val base = (words.size - 1 - i) * wb
            for (b in 0 until wb) if (((w ushr b) and 1L) == 1L) into.set(base + b)
        }
    }

    /** Реальная проверка доступа: SELinux может запретить open, даже если File.canRead() == true. */
    private fun probeOpen(d: Dev) {
        try {
            val fd = Os.open(d.path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0)
            try { Os.close(fd) } catch (_: Throwable) { }
            d.readable = true
            d.openErr = ""
        } catch (e: ErrnoException) {
            d.readable = false
            d.openErr = OsConstants.errnoName(e.errno) ?: ("errno " + e.errno)
        } catch (e: Throwable) {
            d.readable = false
            d.openErr = e.javaClass.simpleName
        }
    }

    fun scan(): List<Dev> {
        var out = scanProc()
        if (out.isEmpty()) out = scanGetevent()
        for (d in out) {
            if (d.isGamepad || d.nameHint) probeOpen(d)
            else d.readable = try { File(d.path).canRead() } catch (_: Exception) { false }
        }
        return out
    }

    private fun scanProc(): List<Dev> {
        val out = ArrayList<Dev>()
        val text = try { File("/proc/bus/input/devices").readText() } catch (_: Exception) { return out }
        for (block in text.replace("\r", "").split("\n\n")) {
            var name = ""; var vid = ""; var pid = ""; var bus = ""; var handlers = ""
            var key = ""; var abs = ""; var rel = ""; var prop = ""
            for (line in block.lines()) {
                when {
                    line.startsWith("I:") -> {
                        bus = Regex("Bus=(\\w+)").find(line)?.groupValues?.get(1) ?: ""
                        vid = Regex("Vendor=(\\w+)").find(line)?.groupValues?.get(1) ?: ""
                        pid = Regex("Product=(\\w+)").find(line)?.groupValues?.get(1) ?: ""
                    }
                    line.startsWith("N:") -> name = line.substringAfter("Name=").trim().trim('"')
                    line.startsWith("H:") -> handlers = line.substringAfter("Handlers=")
                    line.startsWith("B: KEY=") -> key = line.substringAfter("KEY=").trim()
                    line.startsWith("B: ABS=") -> abs = line.substringAfter("ABS=").trim()
                    line.startsWith("B: REL=") -> rel = line.substringAfter("REL=").trim()
                    line.startsWith("B: PROP=") -> prop = line.substringAfter("PROP=").trim()
                }
            }
            val evn = handlers.split(" ").firstOrNull { it.startsWith("event") } ?: continue
            val d = Dev("/dev/input/$evn", name, vid, pid, bus)
            parseBits(key, d.keys)
            parseBits(abs, d.abs)
            val relBits = BitSet(); parseBits(rel, relBits)
            d.rel = relBits.get(0) && relBits.get(1) // мышь/тачпад; у геймпадов REL_X/REL_Y не бывает
            val pb = BitSet(); parseBits(prop, pb)
            d.props = if (pb.isEmpty()) 0L else pb.toLongArray()[0]
            out.add(d)
        }
        return out
    }

    private val KEY_NAMES = mapOf(
        "BTN_TRIGGER" to 0x120, "BTN_THUMB" to 0x121, "BTN_THUMB2" to 0x122, "BTN_TOP" to 0x123,
        "BTN_TOP2" to 0x124, "BTN_PINKIE" to 0x125, "BTN_BASE" to 0x126, "BTN_BASE2" to 0x127,
        "BTN_BASE3" to 0x128, "BTN_BASE4" to 0x129, "BTN_BASE5" to 0x12a, "BTN_BASE6" to 0x12b,
        "BTN_DEAD" to 0x12f, "BTN_SOUTH" to 0x130, "BTN_A" to 0x130, "BTN_GAMEPAD" to 0x130,
        "BTN_EAST" to 0x131, "BTN_B" to 0x131, "BTN_C" to 0x132, "BTN_NORTH" to 0x133, "BTN_X" to 0x133,
        "BTN_WEST" to 0x134, "BTN_Y" to 0x134, "BTN_Z" to 0x135, "BTN_TL" to 0x136, "BTN_TR" to 0x137,
        "BTN_TL2" to 0x138, "BTN_TR2" to 0x139, "BTN_SELECT" to 0x13a, "BTN_START" to 0x13b,
        "BTN_MODE" to 0x13c, "BTN_THUMBL" to 0x13d, "BTN_THUMBR" to 0x13e
    )
    private val ABS_NAMES = mapOf(
        "ABS_X" to 0, "ABS_Y" to 1, "ABS_Z" to 2, "ABS_RX" to 3, "ABS_RY" to 4, "ABS_RZ" to 5,
        "ABS_THROTTLE" to 6, "ABS_RUDDER" to 7, "ABS_WHEEL" to 8, "ABS_GAS" to 9, "ABS_BRAKE" to 10,
        "ABS_HAT0X" to 16, "ABS_HAT0Y" to 17, "ABS_HAT1X" to 18, "ABS_HAT1Y" to 19,
        "ABS_MT_POSITION_X" to 0x35, "ABS_MT_POSITION_Y" to 0x36
    )

    /** Запасной путь, если /proc/bus/input/devices недоступен: «getevent -pl». */
    private fun scanGetevent(): List<Dev> {
        val out = ArrayList<Dev>()
        val r = Shell.run("getevent -pl 2>&1", 4000)
        var path = ""
        var name = ""
        var section = ""
        var keyText = StringBuilder()
        var absText = StringBuilder()
        fun flush() {
            if (path.isEmpty()) return
            val d = Dev(path, name, "", "")
            collect(keyText.toString(), d, "KEY")
            collect(absText.toString(), d, "ABS")
            out.add(d)
        }
        for (raw in r.out.lines()) {
            val line = raw.trim()
            if (line.startsWith("add device")) {
                flush()
                path = line.substringAfter(":").trim()
                name = ""; section = ""
                keyText = StringBuilder(); absText = StringBuilder()
                continue
            }
            if (path.isEmpty()) continue
            when {
                line.startsWith("name:") -> name = line.substringAfter("\"").substringBeforeLast("\"")
                line.startsWith("KEY (") -> { section = "KEY"; keyText.append(' ').append(line.substringAfter(":")) }
                line.startsWith("ABS (") -> { section = "ABS"; absText.append(' ').append(line.substringAfter(":")) }
                line.contains(" (") && line.substringBefore(" (").all { it.isUpperCase() } -> section = ""
                line.startsWith("input props:") -> section = ""
                section == "KEY" -> keyText.append(' ').append(line)
                section == "ABS" -> absText.append(' ').append(line)
            }
        }
        flush()
        return out
    }

    private fun collect(text: String, d: Dev, section: String) {
        for (tok in text.trim().split(Regex("[\\s:,]+"))) {
            if (tok.isEmpty()) continue
            if (section == "KEY") {
                val c = KEY_NAMES[tok] ?: if (Regex("[0-9a-fA-F]{4}").matches(tok)) tok.toInt(16) else continue
                d.keys.set(c)
            } else {
                val c = ABS_NAMES[tok] ?: continue
                d.abs.set(c)
            }
        }
    }

    /**
     * Автовыбор. Если путь выбран вручную и устройство существует — берём его.
     * Иначе: лучшее по score среди геймпадов (доступные для чтения — приоритетнее).
     */
    fun pick(list: List<Dev>, selected: String, preferName: String = ""): Dev? {
        // Номер eventN меняется при каждом переподключении Bluetooth — устаревший выбор,
        // указывающий на тачскрин, игнорируем.
        if (selected.isNotEmpty()) list.firstOrNull { it.path == selected && !it.isTouchscreen }?.let { return it }
        return candidates(list).maxByOrNull { it.score() + if (preferName.isNotEmpty() && it.name == preferName) 1000 else 0 }
    }

    fun candidates(list: List<Dev>): List<Dev> =
        list.filter { it.isGamepad || (it.nameHint && it.padKeys > 0 && !it.isTouchscreen) }

    fun toJson(list: List<Dev>): String {
        val a = JSONArray()
        for (d in list) a.put(d.toJson())
        return a.toString()
    }
}
