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

class DashboardFragment : Fragment(), ShizukuManager.Listener {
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

    private fun doReset() {
        Actions.emergencyReset(requireContext())
        Ui.toast(requireContext(), R.string.reset_sent)
        view?.postDelayed({ if (_b != null) update() }, 800)
    }

    override fun onStart() {
        super.onStart()
        ShizukuManager.addListener(this)
        ShizukuManager.refresh()
        update()
    }

    override fun onStop() {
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
        bb.tvServiceState.text = getString(
            if (ShizukuManager.isConnected) R.string.svc_connected else R.string.svc_disconnected
        ) + (if (ShizukuManager.shizukuUid >= 0) "  (" + getString(if (ShizukuManager.shizukuUid == 0) R.string.via_root else R.string.via_adb) + ")" else "")
        bb.tvGamepad.text = gamepadText()
        bb.tvForeground.text = getString(R.string.foreground_fmt, ShizukuManager.fgPkg.ifEmpty { "—" })
        bb.tvSafeBanner.visibility = if (st.safeMode) View.VISIBLE else View.GONE
        bb.boxResize.visibility = if (st.resizeActive) View.VISIBLE else View.GONE
    }

    /** Геймпад: активная сессия чтения -> найденный в /dev/input -> видимый только системе Android -> нет. */
    private fun gamepadText(): String {
        val ctx = requireContext()
        if (ShizukuManager.gamepadConnected) {
            return getString(R.string.gamepad_on, ShizukuManager.gamepadName) +
                    (if (ShizukuManager.gamepadCompat) " [" + getString(R.string.compat_mode) + "]" else "")
        }
        val pad = ShizukuManager.pads.firstOrNull { it.readable } ?: ShizukuManager.pads.firstOrNull()
        if (pad != null) {
            return if (pad.readable) getString(R.string.gamepad_found, pad.name)
            else getString(R.string.gamepad_found_noaccess, pad.name, pad.err.ifEmpty { "?" })
        }
        val sys = systemPads(ctx)
        if (sys.isNotEmpty()) return getString(R.string.gamepad_system_only, sys.joinToString())
        return getString(R.string.gamepad_off)
    }

    /** Геймпады, которые видит сам Android (без привилегий) — для отличия «не подключён» от «нет доступа к /dev/input». */
    private fun systemPads(ctx: android.content.Context): List<String> = try {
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
