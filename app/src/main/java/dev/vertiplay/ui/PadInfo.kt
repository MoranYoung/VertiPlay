package dev.vertiplay.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.BatteryState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import dev.vertiplay.shizuku.ShizukuManager
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.UUID

/** Сведения о подключённых геймпадах глазами Android: наличие и уровень заряда. */
object PadInfo {
    /** Откуда получен уровень заряда (нужно только для диагностики). */
    enum class Source { INPUT, BLUETOOTH, SYSFS }

    class Battery(val deviceName: String, val percent: Int, val charging: Boolean, val source: Source = Source.INPUT)

    fun isPadSource(src: Int): Boolean =
        (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

    fun isPadEvent(ev: KeyEvent): Boolean = isPadSource(ev.source) || KeyEvent.isGamepadButton(ev.keyCode) ||
        ev.device?.let { !it.isVirtual && isPadSource(it.sources) } == true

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
        if (!connected()) { sysfsCache = null; gattCache = null; gattAt = 0L; return null }
        inputBattery()?.let { return it }
        if (ctx != null) bluetoothBattery(ctx)?.let { return it }
        return gattCache ?: sysfsCache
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

    fun hasBluetoothPermission(ctx: Context): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= 31) android.Manifest.permission.BLUETOOTH_CONNECT else android.Manifest.permission.BLUETOOTH
        return ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    }

    /** Сопряжённые Bluetooth-устройства, похожие на подключённые геймпады: сначала по имени, затем по классу. */
    @SuppressLint("MissingPermission")
    private fun bluetoothPads(ctx: Context): List<BluetoothDevice> = try {
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
        if (!hasBluetoothPermission(ctx) || adapter == null || !adapter.isEnabled) emptyList() else {
            val names = pads().map { it.name.lowercase().trim() }.filter { it.isNotEmpty() }
            val bonded = adapter.bondedDevices.orEmpty().toList()
            val byName = bonded.filter { dev ->
                val n = dev.name?.lowercase()?.trim()
                !n.isNullOrEmpty() && names.any { it == n || it.contains(n) || n.contains(it) }
            }
            byName.ifEmpty {
                // имя в InputDevice иногда отличается от имени Bluetooth: берём устройства класса «джойстик/геймпад»
                bonded.filter { val c = it.bluetoothClass?.deviceClass; c == 0x0504 || c == 0x0508 }
                    .filter { isConnected(it) }
            }
        }
    } catch (_: Throwable) { emptyList() }

    private fun hidden(dev: BluetoothDevice, name: String): Any? = try {
        HiddenApiBypass.invoke(BluetoothDevice::class.java, dev, name)
    } catch (_: Throwable) { null }

    private fun isConnected(dev: BluetoothDevice): Boolean = hidden(dev, "isConnected") as? Boolean ?: false

    @SuppressLint("MissingPermission")
    private fun bluetoothBattery(ctx: Context): Battery? {
        for (dev in bluetoothPads(ctx)) {
            // getBatteryLevel — скрытый API: обычная рефлексия на новых Android блокируется
            val lvl = hidden(dev, "getBatteryLevel") as? Int ?: continue
            if (lvl in 0..100) return Battery(dev.name ?: "Bluetooth", lvl, false, Source.BLUETOOTH)
        }
        return null
    }

    // ---- BLE: читаем стандартный Battery Service (0x180F / 0x2A19) напрямую ----

    @Volatile private var gattCache: Battery? = null
    private var gattAt = 0L
    private var gatt: BluetoothGatt? = null
    private val main = Handler(Looper.getMainLooper())
    @SuppressLint("MissingPermission")
    private val closeGatt = Runnable {
        try { gatt?.close() } catch (_: Throwable) { }
        gatt = null
    }

    @SuppressLint("MissingPermission")
    private fun readGatt(ctx: Context, done: () -> Unit) {
        val now = SystemClock.elapsedRealtime()
        if (gatt != null || (gattAt != 0L && now - gattAt < 30_000)) return
        val dev = bluetoothPads(ctx).firstOrNull {
            it.type != BluetoothDevice.DEVICE_TYPE_CLASSIC && isConnected(it)
        } ?: return
        gattAt = now
        val service = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        val level = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
                else main.post(closeGatt)
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val c = g.getService(service)?.getCharacteristic(level)
                if (c == null || !g.readCharacteristic(c)) main.post(closeGatt)
            }

            private fun result(value: ByteArray?, status: Int) {
                val pct = value?.firstOrNull()?.toInt()?.and(0xff)
                if (status == BluetoothGatt.GATT_SUCCESS && pct != null && pct in 0..100) {
                    gattCache = Battery(dev.name ?: "BLE", pct, false, Source.BLUETOOTH)
                    main.post(done)
                }
                main.post(closeGatt)
            }

            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
                result(value, status)

            @Deprecated("Android 12 и старше")
            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT < 33) result(c.value, status)
            }
        }
        try {
            gatt = dev.connectGatt(ctx.applicationContext, false, callback, BluetoothDevice.TRANSPORT_LE)
            main.removeCallbacks(closeGatt)
            main.postDelayed(closeGatt, 8000)
        } catch (_: Throwable) { gatt = null }
    }

    // ---- sysfs через Shizuku: /sys/class/power_supply/<dev>/{capacity,status,scope,model_name} ----

    @Volatile private var sysfsCache: Battery? = null
    private var sysfsAt = 0L

    private const val SYSFS_CMD = "grep -H -s . /sys/class/power_supply/*/capacity /sys/class/power_supply/*/status " +
        "/sys/class/power_supply/*/scope /sys/class/power_supply/*/model_name /sys/class/power_supply/*/capacity_level"

    /**
     * Обновить запасной источник заряда (sysfs через Shizuku). Не чаще раза в 10 секунд;
     * [done] вызывается в главном потоке, когда пришёл новый результат.
     */
    fun refresh(ctx: Context, done: () -> Unit) {
        if (!connected()) return
        readGatt(ctx.applicationContext, done)
        if (ShizukuManager.service == null) return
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
            // часть драйверов (Nintendo и др.) сообщает только словесный уровень
            val pct = p["capacity"]?.toIntOrNull()?.takeIf { it in 0..100 }
                ?: when (p["capacity_level"]) {
                    "Full" -> 100; "High" -> 75; "Normal" -> 50; "Low" -> 20; "Critical" -> 5
                    else -> continue
                }
            val model = p["model_name"].orEmpty()
            val b = Battery(model.ifEmpty { dir }, pct, p["status"].equals("Charging", ignoreCase = true), Source.SYSFS)
            if (names.any { it == model.lowercase() || dir.lowercase().contains(it) }) return b
            if (fallback == null) fallback = b
        }
        return fallback
    }
}
