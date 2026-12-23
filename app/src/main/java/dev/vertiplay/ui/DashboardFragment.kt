package dev.vertiplay.ui

import android.content.Intent
import android.os.Bundle
import android.view.InputDevice
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
    override fun padPrimaryLabel(): Int =
        if (_b?.btnShizukuAction?.visibility == View.VISIBLE) R.string.pad_act_shizuku else R.string.pad_act_wizard

    override fun onPadPrimary(): Boolean {
        val bb = _b ?: return false
        if (bb.btnShizukuAction.visibility == View.VISIBLE) bb.btnShizukuAction.performClick() else bb.btnWizard.performClick()
        return true
    }

    override fun onPadConnection(connected: Boolean) {
        _b?.tvPadSelect?.visibility = if (connected) View.VISIBLE else View.GONE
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
        bb.btnShizukuAction.visibility = if (s == ShizukuManager.State.CONNECTED || s == ShizukuManager.State.BINDING) View.GONE else View.VISIBLE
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
        bb.tvGamepad.text = gamepadText() + batterySuffix()
        bb.tvPadSelect.visibility = if (PadInfo.connected()) View.VISIBLE else View.GONE
        (activity as? MainActivity)?.updatePadHints()
        bb.tvForeground.text = getString(R.string.foreground_fmt, ShizukuManager.fgPkg.ifEmpty { "—" })
        bb.tvSafeBanner.visibility = if (st.safeMode) View.VISIBLE else View.GONE
        bb.boxResize.visibility = if (st.resizeActive) View.VISIBLE else View.GONE
    }

    private fun batterySuffix(): String {
        val bat = PadInfo.battery() ?: return ""
        return "  ·  " + getString(R.string.pad_battery_short, bat.percent) + (if (bat.charging) " ⚡" else "")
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
