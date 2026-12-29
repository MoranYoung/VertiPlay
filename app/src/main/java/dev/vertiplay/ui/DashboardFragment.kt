package dev.vertiplay.ui

import android.content.Intent
import android.os.Bundle
import android.view.InputDevice
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import dev.vertiplay.R
import dev.vertiplay.data.Settings
import dev.vertiplay.databinding.FragmentDashboardBinding
import dev.vertiplay.service.Actions
import dev.vertiplay.shizuku.ShizukuManager

class DashboardFragment : Fragment(), ShizukuManager.Listener, PadScreen {
    private var _b: FragmentDashboardBinding? = null
    private val b get() = _b!!

    override fun onCreateView(i: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        _b = FragmentDashboardBinding.inflate(i, c, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ctx = requireContext()
        b.btnSettings.setOnClickListener { startActivity(Intent(ctx, SettingsActivity::class.java)) }
        b.btnEmergency.setOnClickListener { doReset() }
        b.btnBannerReset.setOnClickListener { doReset() }
        b.btnWizard.setOnClickListener { startActivity(Intent(ctx, WizardActivity::class.java)) }
        b.btnShizukuAction.setOnClickListener {
            when (ShizukuManager.state) {
                ShizukuManager.State.NEED_PERMISSION, ShizukuManager.State.DENIED -> ShizukuManager.requestPermission()
                ShizukuManager.State.READY -> ShizukuManager.bind()
                ShizukuManager.State.NOT_INSTALLED -> startActivity(Intent(ctx, WizardActivity::class.java))
                else -> if (!Ui.openShizuku(ctx)) startActivity(Intent(ctx, WizardActivity::class.java))
            }
        }
    }

    // ---- геймпад: START — подключить Shizuku (если не подключён) или открыть мастер ----
    private var padHints = false

    override fun onPadPrimary(): Boolean {
        val bb = _b ?: return false
        if (bb.btnShizukuAction.isVisible) bb.btnShizukuAction.performClick() else bb.btnWizard.performClick()
        return true
    }

    override fun onPadHints(show: Boolean) {
        padHints = show
        showPadHints()
    }

    private fun showPadHints() {
        val bb = _b ?: return
        bb.tvPadSelect.isVisible = padHints
        bb.tvPadStartShizuku.isVisible = padHints && bb.btnShizukuAction.isVisible
        bb.tvPadStartWizard.isVisible = padHints && !bb.btnShizukuAction.isVisible
    }

    private fun doReset() {
        Actions.emergencyReset(requireContext())
        Ui.toast(requireContext(), R.string.reset_sent)
        view?.postDelayed({ if (_b != null) update() }, 800)
    }

    private val batteryTick = object : Runnable {
        override fun run() {
            if (_b == null) return
            update()
            view?.postDelayed(this, 15000)
        }
    }

    override fun onStart() {
        super.onStart()
        ShizukuManager.addListener(this)
        ShizukuManager.refresh()
        update()
        view?.postDelayed(batteryTick, 15000)
    }

    override fun onStop() {
        view?.removeCallbacks(batteryTick)
        ShizukuManager.removeListener(this)
        super.onStop()
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }

    private fun update() {
        val bb = _b ?: return
        val st = Settings.get(requireContext())
        val s = ShizukuManager.state
        val (title, hint) = Ui.shizukuHintRes(s)
        bb.tvShizukuState.text = getString(title)
        bb.tvShizukuHint.text = getString(hint)
        bb.btnShizukuAction.isVisible = s != ShizukuManager.State.CONNECTED && s != ShizukuManager.State.BINDING
        bb.btnShizukuAction.setText(
            when (s) {
                ShizukuManager.State.NEED_PERMISSION, ShizukuManager.State.DENIED -> R.string.grant_shizuku
                ShizukuManager.State.READY -> R.string.connect
                ShizukuManager.State.NOT_INSTALLED -> R.string.open_wizard
                else -> R.string.open_shizuku
            }
        )
        val svc = getString(if (ShizukuManager.isConnected) R.string.svc_connected else R.string.svc_disconnected)
        bb.tvServiceState.text = if (ShizukuManager.shizukuUid >= 0) {
            getString(R.string.svc_state_via, svc, getString(if (ShizukuManager.shizukuUid == 0) R.string.via_root else R.string.via_adb))
        } else svc
        bb.tvGamepad.text = gamepadLine()
        // запасной источник заряда (sysfs через Shizuku) обновляется асинхронно и перерисовывает строку сам
        PadInfo.refresh(requireContext()) { if (_b != null && isAdded) update() }
        (activity as? MainActivity)?.updatePadHints()
        showPadHints()
        bb.tvForeground.text = getString(R.string.foreground_fmt, ShizukuManager.fgPkg.ifEmpty { "—" })
        bb.tvSafeBanner.isVisible = st.safeMode
        bb.boxResize.isVisible = st.resizeActive
    }

    /** Строка статуса геймпада; заряд добавляется строковым ресурсом с плейсхолдерами (без склейки текста). */
    private fun gamepadLine(): String {
        val base = gamepadText()
        val bat = PadInfo.battery(requireContext()) ?: return base
        return getString(if (bat.charging) R.string.pad_line_battery_charging else R.string.pad_line_battery, base, bat.percent)
    }

    /** Геймпад: активная сессия чтения -> найденный в /dev/input -> видимый только системе Android -> нет. */
    private fun gamepadText(): String {
        if (ShizukuManager.gamepadConnected) {
            return getString(R.string.gamepad_on, ShizukuManager.gamepadName) +
                    (if (ShizukuManager.gamepadCompat) " [" + getString(R.string.compat_mode) + "]" else "")
        }
        val pad = ShizukuManager.pads.firstOrNull { it.readable } ?: ShizukuManager.pads.firstOrNull()
        if (pad != null) {
            return if (pad.readable) getString(R.string.gamepad_found, pad.name)
            else getString(R.string.gamepad_found_noaccess, pad.name, pad.err.ifEmpty { "?" })
        }
        val sys = systemPads()
        if (sys.isNotEmpty()) return getString(R.string.gamepad_system_only, sys.joinToString())
        return getString(R.string.gamepad_off)
    }

    /** Геймпады, которые видит сам Android (без привилегий) — для отличия «не подключён» от «нет доступа к /dev/input». */
    private fun systemPads(): List<String> = try {
        InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter { d ->
            !d.isVirtual &&
                    ((d.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                            (d.sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK)
        }.map { it.name }
    } catch (_: Throwable) { emptyList() }

    override fun onPads() = update()
    override fun onState(s: ShizukuManager.State) = update()
    override fun onGamepad(connected: Boolean, name: String, compat: Boolean) = update()
    override fun onForeground(pkg: String, act: String, method: Int) = update()
    override fun onScreen(resized: Boolean, w: Int, h: Int) = update()
    override fun onRule(pkg: String) = update()
}
