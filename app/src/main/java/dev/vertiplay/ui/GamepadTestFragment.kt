package dev.vertiplay.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import dev.vertiplay.R
import dev.vertiplay.data.Settings
import dev.vertiplay.databinding.FragmentGamepadTestBinding
import dev.vertiplay.mapper.Codes
import dev.vertiplay.shizuku.ShizukuManager

/**
 * Вкладка «Геймпад»: проверка до запуска игры, что геймпад соединён с приложением и работает.
 * Два независимых канала:
 *  1) «мост VertiPlay» — сырые события evdev из привилегированного сервиса (ровно то, что получит маппер);
 *  2) уровень Android — обычные KeyEvent/MotionEvent (работает даже без Shizuku).
 */
class GamepadTestFragment : Fragment(), ShizukuManager.Listener, PadScreen {
    private var _b: FragmentGamepadTestBinding? = null
    private val b get() = _b!!

    /** Тест геймпада: кнопки только проверяются и не управляют приложением. */
    var testMode = false
        private set
    private var padHints = false
    private val exitTest = Runnable { setTestMode(false) }
    private var exitPending = false

    private val btPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) renderBattery()
        else {
            // система больше не показывает запрос — открываем разрешения приложения
            val ctx = context ?: return@registerForActivityResult
            startActivity(
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
            )
        }
    }
    private val log = ArrayList<String>()
    private var gotRaw = false
    private var gotAndroid = false
    private var monitorOn = false

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val batteryTick = object : Runnable {
        override fun run() {
            if (_b == null) return
            renderBattery()
            main.postDelayed(this, 5000)
        }
    }

    override fun onPadPrimary(): Boolean { clearAll(); return _b != null }

    override fun onPadHints(show: Boolean) {
        padHints = show
        val bb = _b ?: return
        bb.tvPadStart.isVisible = show && !testMode
        // кнопка прерывания управления нужна только когда геймпад вообще управляет приложением
        bb.gtTestBox.isVisible = Settings.get(requireContext()).padControl
    }

    override fun onCreateView(i: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        _b = FragmentGamepadTestBinding.inflate(i, c, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        b.gtBtnClear.setOnClickListener { clearAll() }
        b.gtBtnTest.setOnClickListener { setTestMode(!testMode) }
        b.gtBtnBtPerm.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 31) btPermission.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
        }
        setTestMode(false)
    }

    private fun setTestMode(on: Boolean) {
        testMode = on
        exitPending = false
        main.removeCallbacks(exitTest)
        val bb = _b ?: return
        bb.gtBtnTest.setText(if (on) R.string.gt_test_stop else R.string.gt_test_start)
        bb.gtTvTestHint.setText(if (on) R.string.gt_test_on_hint else R.string.gt_test_off_hint)
        bb.tvPadStart.isVisible = padHints && !on
    }

    /** Выход из теста без касания экрана: удерживать SELECT + START одну секунду. */
    private fun checkExitCombo() {
        val bb = _b ?: return
        val combo = testMode && bb.gtPadView.isDown("SELECT") && bb.gtPadView.isDown("START")
        if (combo && !exitPending) {
            exitPending = true
            main.postDelayed(exitTest, 1000)
        } else if (!combo && exitPending) {
            exitPending = false
            main.removeCallbacks(exitTest)
        }
    }

    // ---------------- события Android (приходят из MainActivity) ----------------

    fun handleKey(ev: KeyEvent) {
        if (_b == null) return
        val down = ev.action == KeyEvent.ACTION_DOWN
        if (down && ev.repeatCount > 0) return
        val name = KeyEvent.keyCodeToString(ev.keyCode).removePrefix("KEYCODE_")
        gotAndroid = true
        addLog("Android  $name ${if (down) "↓" else "↑"}")
        // если работает мост VertiPlay, схему рисует он (там раскладка уже приведена к единой)
        if (!gotRaw) androidPadName(ev.keyCode)?.let { b.gtPadView.setDown(it, down) }
        checkExitCombo()
        render()
    }

    fun handleMotion(ev: MotionEvent) {
        if (_b == null || ev.actionMasked != MotionEvent.ACTION_MOVE) return
        gotAndroid = true
        if (!gotRaw) {
            val dev = ev.device
            fun has(axis: Int) = dev?.getMotionRange(axis) != null
            // У большинства сторонних геймпадов правый стик — это Z/RZ, а RX/RY — только запасной вариант
            val zIsStick = has(MotionEvent.AXIS_Z) && has(MotionEvent.AXIS_RZ)
            val rx = if (zIsStick) MotionEvent.AXIS_Z else MotionEvent.AXIS_RX
            val ry = if (zIsStick) MotionEvent.AXIS_RZ else MotionEvent.AXIS_RY
            val pv = b.gtPadView
            pv.setAxis("LX", ev.getAxisValue(MotionEvent.AXIS_X)); pv.setAxis("LY", ev.getAxisValue(MotionEvent.AXIS_Y))
            pv.setAxis("RX", ev.getAxisValue(rx)); pv.setAxis("RY", ev.getAxisValue(ry))
            pv.setAxis("LT", maxOf(ev.getAxisValue(MotionEvent.AXIS_LTRIGGER), ev.getAxisValue(MotionEvent.AXIS_BRAKE)))
            pv.setAxis("RT", maxOf(ev.getAxisValue(MotionEvent.AXIS_RTRIGGER), ev.getAxisValue(MotionEvent.AXIS_GAS)))
            pv.setAxis("HX", ev.getAxisValue(MotionEvent.AXIS_HAT_X)); pv.setAxis("HY", ev.getAxisValue(MotionEvent.AXIS_HAT_Y))
        }
    }

    private fun isPadSource(src: Int): Boolean = PadInfo.isPadSource(src)

    override fun onStart() {
        super.onStart()
        ShizukuManager.addListener(this)
        ShizukuManager.refresh()
        startMonitor()
        render()
        main.removeCallbacks(batteryTick)
        main.post(batteryTick)
    }

    override fun onStop() {
        setTestMode(false)
        main.removeCallbacks(batteryTick)
        ShizukuManager.removeListener(this)
        if (monitorOn) {
            monitorOn = false
            ShizukuManager.async { it.setMonitor(false, false) }
        }
        super.onStop()
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }

    private fun startMonitor() {
        if (ShizukuManager.service == null) return
        monitorOn = true
        ShizukuManager.async { it.setMonitor(true, false) }
    }

    private fun clearAll() {
        log.clear()
        _b?.gtPadView?.clear()
        gotRaw = false; gotAndroid = false
        render()
    }

    private fun addLog(s: String) {
        log.add(0, s)
        while (log.size > 30) log.removeAt(log.size - 1)
    }

    // ---------------- события моста (сырые) ----------------

    override fun onRaw(data: IntArray) {
        if (_b == null) return
        var i = 0
        while (i + 3 < data.size) {
            val type = data[i]; val code = data[i + 1]; val v = data[i + 2]; val norm = data[i + 3]
            i += 4
            when (type) {
                1 -> {
                    if (v == 2) continue
                    val n = Codes.keyName(code)
                    rawPadName(code)?.let { b.gtPadView.setDown(it, v != 0) }
                    gotRaw = true
                    addLog("VertiPlay  $n ${if (v != 0) "↓" else "↑"}")
                }
                3 -> {
                    gotRaw = true
                    rawPadAxis(code)?.let { b.gtPadView.setAxis(it, if (code == Codes.ABS_HAT0X || code == Codes.ABS_HAT0Y) v.toFloat() else norm / 1000f) }
                }
            }
        }
        checkExitCombo()
        render()
    }

    override fun onState(s: ShizukuManager.State) {
        if (s == ShizukuManager.State.CONNECTED && !monitorOn && _b != null) startMonitor()
        render()
    }

    override fun onPads() { renderBattery(); render() }
    override fun onGamepad(connected: Boolean, name: String, compat: Boolean) { renderBattery(); render() }

    // ---------------- отображение ----------------

    private fun androidPads(): List<String> = try {
        InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter { d ->
            !d.isVirtual && isPadSource(d.sources)
        }.map { it.name }
    } catch (_: Throwable) { emptyList() }

    /** Заряд геймпада: текст + полоска в карточке «Подключение» и значок на схеме. */
    private fun renderBattery() {
        val bb = _b ?: return
        if (!isAdded) return
        bb.gtBtnBtPerm.isVisible = PadInfo.connected() && !PadInfo.hasBluetoothPermission(requireContext())
        val bat = PadInfo.battery(requireContext())
        PadInfo.refresh(requireContext()) { if (_b != null && isAdded) renderBattery() }
        if (bat != null) {
            bb.gtPadView.setBattery(bat.percent, bat.charging)
            bb.gtBatteryBox.isVisible = true
            bb.gtTvBattery.text = getString(if (bat.charging) R.string.gt_battery_charging_fmt else R.string.gt_battery, bat.percent)
            bb.gtBatteryBar.setProgressCompat(bat.percent, true)
            val col = when {
                bat.percent <= 15 -> R.color.vp_bad
                bat.percent <= 35 -> R.color.vp_warn
                else -> R.color.vp_ok
            }
            bb.gtBatteryBar.setIndicatorColor(androidx.core.content.ContextCompat.getColor(requireContext(), col))
        } else {
            bb.gtPadView.setBattery(-1, false)
            if (PadInfo.connected()) {
                bb.gtBatteryBox.isVisible = true
                bb.gtTvBattery.text = getString(
                    when {
                        !PadInfo.hasBluetoothPermission(requireContext()) -> R.string.gt_battery_no_permission
                        ShizukuManager.service == null -> R.string.gt_battery_no_shizuku
                        else -> R.string.gt_battery_unknown
                    }
                )
                bb.gtBatteryBar.setProgressCompat(0, false)
            } else bb.gtBatteryBox.isVisible = false
        }
    }

    private fun render() {
        val bb = _b ?: return
        if (!isAdded) return

        // статус моста VertiPlay
        bb.gtTvVp.text = when {
            ShizukuManager.service == null -> "○ " + getString(R.string.gt_service_off)
            ShizukuManager.gamepadConnected -> "● " + getString(R.string.gamepad_on, ShizukuManager.gamepadName) +
                (if (ShizukuManager.gamepadCompat) " [" + getString(R.string.compat_mode) + "]" else "")
            else -> {
                val pad = ShizukuManager.pads.firstOrNull { it.readable } ?: ShizukuManager.pads.firstOrNull()
                when {
                    pad == null -> "○ " + getString(R.string.gamepad_off)
                    pad.readable -> "● " + getString(R.string.gamepad_found, pad.name)
                    else -> "○ " + getString(R.string.gamepad_found_noaccess, pad.name, pad.err.ifEmpty { "?" })
                }
            }
        }
        val ap = androidPads()
        bb.gtTvAndroid.text = if (ap.isEmpty()) "○ " + getString(R.string.gt_android_none)
        else "● " + getString(R.string.gt_android_pads, ap.joinToString())

        val verdict = when {
            gotRaw -> R.string.gt_ok
            gotAndroid -> R.string.gt_ok_android
            else -> 0
        }
        bb.gtTvVerdict.isVisible = verdict != 0
        if (verdict != 0) bb.gtTvVerdict.setText(verdict)

        bb.gtTvLog.text = if (log.isEmpty()) getString(R.string.gt_waiting) else log.joinToString("\n")
    }

    /** Код evdev → имя кнопки на схеме. */
    private fun rawPadName(code: Int): String? = when (code) {
        Codes.BTN_SOUTH -> "A"; Codes.BTN_EAST -> "B"; Codes.BTN_NORTH -> "X"; Codes.BTN_WEST -> "Y"
        Codes.BTN_TL -> "LB"; Codes.BTN_TR -> "RB"; Codes.BTN_TL2 -> "LT"; Codes.BTN_TR2 -> "RT"
        Codes.BTN_SELECT -> "SELECT"; Codes.BTN_START -> "START"; Codes.BTN_MODE -> "MODE"
        Codes.BTN_THUMBL -> "L3"; Codes.BTN_THUMBR -> "R3"
        Codes.BTN_DPAD_UP -> "UP"; Codes.BTN_DPAD_DOWN -> "DOWN"; Codes.BTN_DPAD_LEFT -> "LEFT"; Codes.BTN_DPAD_RIGHT -> "RIGHT"
        else -> null
    }

    /** Ось evdev → имя оси на схеме (триггеры — 0..1, стики — −1..1, хат — −1/0/1). */
    private fun rawPadAxis(code: Int): String? = when (code) {
        Codes.ABS_X -> "LX"; Codes.ABS_Y -> "LY"; Codes.ABS_RX -> "RX"; Codes.ABS_RY -> "RY"
        Codes.ABS_Z, Codes.ABS_BRAKE -> "LT"; Codes.ABS_RZ, Codes.ABS_GAS -> "RT"
        Codes.ABS_HAT0X -> "HX"; Codes.ABS_HAT0Y -> "HY"
        else -> null
    }

    private fun androidPadName(keyCode: Int): String? = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> "A"; KeyEvent.KEYCODE_BUTTON_B -> "B"
        KeyEvent.KEYCODE_BUTTON_X -> "X"; KeyEvent.KEYCODE_BUTTON_Y -> "Y"
        KeyEvent.KEYCODE_BUTTON_L1 -> "LB"; KeyEvent.KEYCODE_BUTTON_R1 -> "RB"
        KeyEvent.KEYCODE_BUTTON_L2 -> "LT"; KeyEvent.KEYCODE_BUTTON_R2 -> "RT"
        KeyEvent.KEYCODE_BUTTON_SELECT -> "SELECT"; KeyEvent.KEYCODE_BUTTON_START -> "START"
        KeyEvent.KEYCODE_BUTTON_MODE -> "MODE"
        KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"; KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
        KeyEvent.KEYCODE_DPAD_UP -> "UP"; KeyEvent.KEYCODE_DPAD_DOWN -> "DOWN"
        KeyEvent.KEYCODE_DPAD_LEFT -> "LEFT"; KeyEvent.KEYCODE_DPAD_RIGHT -> "RIGHT"
        else -> null
    }
}
