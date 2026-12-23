package dev.vertiplay.ui

import android.content.Context
import android.hardware.BatteryState
import android.os.Build
import android.view.InputDevice
import android.view.KeyEvent

/** Сведения о подключённых геймпадах глазами Android: наличие и уровень заряда. */
object PadInfo {
    class Battery(val deviceName: String, val percent: Int, val charging: Boolean)

    fun isPadSource(src: Int): Boolean =
        (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

    fun isPadEvent(ev: KeyEvent): Boolean = isPadSource(ev.source) || KeyEvent.isGamepadButton(ev.keyCode)

    /** Физические (не виртуальные) геймпады, которые видит Android. */
    fun pads(): List<InputDevice> = try {
        InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
            .filter { !it.isVirtual && isPadSource(it.sources) }
    } catch (_: Throwable) { emptyList() }

    fun connected(): Boolean = pads().isNotEmpty()

    /**
     * Заряд первого геймпада, который его сообщает (Android 12+, minSdk здесь 30 — поэтому проверка версии).
     * null — геймпад не подключён или не передаёт уровень заряда по HID.
     */
    @Suppress("UNUSED_PARAMETER")
    fun battery(ctx: Context? = null): Battery? {
        if (Build.VERSION.SDK_INT < 31) return null
        for (d in pads()) {
            try {
                val bs = d.batteryState
                if (!bs.isPresent) continue
                val cap = bs.capacity
                if (cap.isNaN() || cap < 0f) continue
                val pct = Math.round(cap * 100f).coerceIn(0, 100)
                val chg = bs.status == BatteryState.STATUS_CHARGING
                return Battery(d.name, pct, chg)
            } catch (_: Throwable) { }
        }
        return null
    }
}
