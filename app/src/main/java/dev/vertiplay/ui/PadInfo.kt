package dev.vertiplay.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.BatteryState
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import dev.vertiplay.shizuku.ShizukuManager

/** Сведения о подключённых геймпадах глазами Android: наличие и уровень заряда. */
object PadInfo {
    /** Откуда получен уровень заряда (нужно только для диагностики). */
    enum class Source { INPUT, BLUETOOTH, SYSFS }

    class Battery(val deviceName: String, val percent: Int, val charging: Boolean, val source: Source = Source.INPUT)

    fun isPadSource(src: Int): Boolean =
        (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

    fun isPadEvent(ev: KeyEvent): Boolean = isPadSource(ev.source) || KeyEvent.isGamepadButton(ev.keyCode)

    // ---- «видел ли я геймпад хотя бы раз по нажатию» — запасной признак для подсказок в интерфейсе ----

    @Volatile private var lastPadKeyAt = 0L

    /** Вызывается из Activity при любой кнопке геймпада (true — первое нажатие): подсказки (LB/RB) должны появиться, даже если Android не пометил устройство как геймпад. */
    fun noteKeyEvent(): Boolean {
        val first = lastPadKeyAt == 0L
        lastPadKeyAt = SystemClock.elapsedRealtime()
        return first
    }

    private fun usedRecently(): Boolean = lastPadKeyAt != 0L

    /** Вызывается, когда Android сообщил об отключении устройства ввода: сбрасываем запасной признак. */
    fun noteDeviceRemoved() {
        if (pads().isEmpty()) lastPadKeyAt = 0L
    }

    private fun allDevices(): List<InputDevice> = try {
        InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter { !it.isVirtual }
    } catch (_: Throwable) { emptyList() }

    /** Физические (не виртуальные) геймпады, которые видит Android. */
    fun pads(): List<InputDevice> = allDevices().filter { isPadSource(it.sources) }

    /** true — Android видит геймпад ИЛИ с него уже приходили нажатия (тогда подсказки тоже нужны). */
    fun connected(): Boolean = pads().isNotEmpty() || usedRecently()

    // ------------------------------------------------------------------------------------------
    //  Заряд
    // ------------------------------------------------------------------------------------------

    /**
     * Заряд геймпада. Источники по порядку:
     *  1) `InputDevice.getBatteryState()` — по всем узлам устройства (у одного геймпада их бывает несколько,
     *     а заряд висит на «соседнем» узле без источника GAMEPAD);
     *  2) Bluetooth (`BluetoothDevice.getBatteryLevel()`, GATT Battery Service) — так большинство BLE‑геймпадов
     *     отдают заряд, и Android в `InputDevice` его не показывает;
     *  3) sysfs `/sys/class/power_supply` через Shizuku (результат кэшируется, см. [refresh]).
     * null — ни один источник заряд не дал.
     */
    fun battery(ctx: Context? = null): Battery? {
        if (!connected()) { sysfsCache = null; return null }
        inputBattery()?.let { return it }
        if (ctx != null) bluetoothBattery(ctx)?.let { return it }
        return sysfsCache
    }

    private fun inputBattery(): Battery? {
        if (Build.VERSION.SDK_INT < 31) return null
        val all = allDevices()
        val pads = all.filter { isPadSource(it.sources) }
        // узлы того же физического устройства (одинаковые vendor/product) тоже проверяем
        val related = all.filter { d ->
            d in pads || (d.vendorId != 0 && pads.any { it.vendorId == d.vendorId && it.productId == d.productId })
        }
        for (d in related) {
            try {
                val bs = d.batteryState
                if (!bs.isPresent) continue
                val cap = bs.capacity
                if (cap.isNaN() || cap < 0f) continue
                val pct = Math.round(cap * 100f).coerceIn(0, 100)
                return Battery(d.name, pct, bs.status == BatteryState.STATUS_CHARGING, Source.INPUT)
            } catch (_: Throwable) { }
        }
        return null
    }

    @SuppressLint("MissingPermission", "DiscouragedPrivateApi", "PrivateApi")
    private fun bluetoothBattery(ctx: Context): Battery? {
        try {
            val perm = if (Build.VERSION.SDK_INT >= 31) android.Manifest.permission.BLUETOOTH_CONNECT else android.Manifest.permission.BLUETOOTH
            if (ctx.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) return null
            val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
            if (!adapter.isEnabled) return null
            val names = pads().map { it.name.lowercase() }
            val method = BluetoothDevice::class.java.getMethod("getBatteryLevel")
            for (dev in adapter.bondedDevices.orEmpty()) {
                val n = (dev.name ?: continue).lowercase()
                if (names.isNotEmpty() && names.none { it == n || it.contains(n) || n.contains(it) }) continue
                val lvl = (method.invoke(dev) as? Int) ?: continue
                if (lvl in 0..100) return Battery(dev.name ?: n, lvl, false, Source.BLUETOOTH)
            }
        } catch (_: Throwable) { }
        return null
    }

    // ---- sysfs через Shizuku: /sys/class/power_supply/<dev>/{capacity,status,scope,model_name} ----

    @Volatile private var sysfsCache: Battery? = null
    private var sysfsAt = 0L

    private const val SYSFS_CMD = "grep -H -s . /sys/class/power_supply/*/capacity /sys/class/power_supply/*/status " +
        "/sys/class/power_supply/*/scope /sys/class/power_supply/*/model_name"

    /**
     * Обновить запасной источник заряда (sysfs через Shizuku). Не чаще раза в 10 секунд;
     * [done] вызывается в главном потоке, когда пришёл новый результат.
     */
    fun refresh(done: () -> Unit) {
        if (ShizukuManager.service == null || !connected()) return
        val now = SystemClock.elapsedRealtime()
        if (now - sysfsAt < 10_000) return
        sysfsAt = now
        ShizukuManager.call(SYSFS_CMD) { out ->
            if (out.startsWith("error")) return@call
            val before = sysfsCache?.percent
            sysfsCache = parseSysfs(out)
            if (sysfsCache?.percent != before) done()
        }
    }

    /** Ищет в выводе устройство с scope=Device (батарея периферии, а не телефона) и непустым capacity. */
    internal fun parseSysfs(out: String): Battery? {
        val props = HashMap<String, HashMap<String, String>>()
        for (line in out.lineSequence()) {
            val m = Regex("^/sys/class/power_supply/([^/]+)/([a-z_]+):(.*)$").find(line.trim()) ?: continue
            props.getOrPut(m.groupValues[1]) { HashMap() }[m.groupValues[2]] = m.groupValues[3].trim()
        }
        val names = pads().map { it.name.lowercase() }
        var fallback: Battery? = null
        for ((dir, p) in props) {
            if (!p["scope"].equals("Device", ignoreCase = true)) continue
            val pct = p["capacity"]?.toIntOrNull()?.takeIf { it in 0..100 } ?: continue
            val model = p["model_name"].orEmpty()
            val b = Battery(model.ifEmpty { dir }, pct, p["status"].equals("Charging", ignoreCase = true), Source.SYSFS)
            if (names.any { it == model.lowercase() || dir.lowercase().contains(it) }) return b
            if (fallback == null) fallback = b
        }
        return fallback
    }
}
