package dev.vertiplay.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.Fragment
import dev.vertiplay.R
import dev.vertiplay.data.JsonStore
import dev.vertiplay.data.Settings
import dev.vertiplay.databinding.FragmentSettingsBinding
import dev.vertiplay.diag.Logger
import dev.vertiplay.service.ProfileSync
import dev.vertiplay.service.VertiPlayService

class SettingsFragment : Fragment() {
    private var _b: FragmentSettingsBinding? = null
    private val b get() = _b!!

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val ctx = requireContext()
            requireContext().contentResolver.openOutputStream(uri)?.use {
                JsonStore.get(ctx).exportPresetsZip(it, JsonStore.get(ctx).allPresets(), true)
            }
            Ui.toast(ctx, R.string.export_done)
        } catch (e: Exception) {
            Logger.e("backup", "экспорт: ${e.message}")
            Ui.toast(requireContext(), R.string.error_generic)
        }
    }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val ctx = requireContext()
            val n = ctx.contentResolver.openInputStream(uri)?.use { JsonStore.get(ctx).importZip(it) } ?: 0
            ProfileSync.pushAll(ctx)
            Ui.toast(ctx, getString(R.string.import_done, n))
        } catch (e: Exception) {
            Logger.e("backup", "импорт: ${e.message}")
            Ui.toast(requireContext(), R.string.error_generic)
        }
    }

    override fun onCreateView(i: LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        _b = FragmentSettingsBinding.inflate(i, c, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ctx = requireContext()
        val st = Settings.get(ctx)
        val overlay = { VertiPlayService.instance?.overlay }

        b.swFloat.isChecked = st.floatingEnabled
        b.swFloat.setOnCheckedChangeListener { _, on -> st.floatingEnabled = on; overlay()?.refreshWindows() }

        Ui.spinner(ctx, b.spinFloatStyle, Ui.arr(ctx, R.array.float_style_entries), st.floatStyle) {
            st.floatStyle = it; overlay()?.refreshWindows()
        }

        b.swBlockInput.isChecked = st.blockSystemInput
        b.swBlockInput.setOnCheckedChangeListener { _, on -> st.blockSystemInput = on; ProfileSync.pushAll(ctx) }

        b.swShiftTop.isChecked = st.shiftTop
        b.swShiftTop.setOnCheckedChangeListener { _, on -> st.shiftTop = on; ProfileSync.pushAll(ctx) }

        b.swApplySelf.isChecked = st.applySelfResolution
        b.swApplySelf.setOnCheckedChangeListener { _, on -> st.applySelfResolution = on; ProfileSync.pushAll(ctx) }

        Ui.seek(b.sbFloatSize, st.floatSizeDp - 32, { p, _ -> b.tvFloatSize.text = getString(R.string.float_size_fmt, 32 + p) }) {
            st.floatSizeDp = 32 + b.sbFloatSize.progress; overlay()?.refreshWindows()
        }
        b.tvFloatSize.text = getString(R.string.float_size_fmt, st.floatSizeDp)
        Ui.seek(b.sbFloatAlpha, st.floatAlpha - 10, { p, _ -> b.tvFloatAlpha.text = getString(R.string.float_alpha_fmt, 10 + p) }) {
            st.floatAlpha = 10 + b.sbFloatAlpha.progress; overlay()?.refreshWindows()
        }
        b.tvFloatAlpha.text = getString(R.string.float_alpha_fmt, st.floatAlpha)

        Ui.spinner(ctx, b.spinVis, Ui.arr(ctx, R.array.vis_global_entries), st.visMode) { st.visMode = it; overlay()?.refreshButtons() }
        Ui.seek(b.sbVisAlpha, st.visAlpha, { p, _ -> b.tvVisAlpha.text = getString(R.string.vis_alpha_fmt, p) }) {
            st.visAlpha = b.sbVisAlpha.progress; overlay()?.refreshButtons()
        }
        b.tvVisAlpha.text = getString(R.string.vis_alpha_fmt, st.visAlpha)

        Ui.seek(b.sbDebounce, st.debounceMs / 50, { p, _ -> b.tvDebounce.text = getString(R.string.debounce_fmt, p * 50) }) {
            st.debounceMs = b.sbDebounce.progress * 50; ProfileSync.pushAll(ctx)
        }
        b.tvDebounce.text = getString(R.string.debounce_fmt, st.debounceMs)
        Ui.seek(b.sbThrottle, (st.tuneThrottleMs - 50) / 10, { p, _ -> b.tvThrottle.text = getString(R.string.throttle_fmt, 50 + p * 10) }) {
            st.tuneThrottleMs = 50 + b.sbThrottle.progress * 10
        }
        b.tvThrottle.text = getString(R.string.throttle_fmt, st.tuneThrottleMs)

        b.swHaptics.isChecked = st.haptics
        b.swHaptics.setOnCheckedChangeListener { _, on -> st.haptics = on }
        b.swSound.isChecked = st.sound
        b.swSound.setOnCheckedChangeListener { _, on -> st.sound = on }
        b.swDnd.isChecked = st.dnd
        b.swDnd.setOnCheckedChangeListener { _, on -> st.dnd = on; ProfileSync.pushAll(ctx) }
        b.swAwake.isChecked = st.keepAwake
        b.swAwake.setOnCheckedChangeListener { _, on -> st.keepAwake = on; overlay()?.refreshWindows() }
        b.swBoot.isChecked = st.bootStart
        b.swBoot.setOnCheckedChangeListener { _, on -> st.bootStart = on }

        Ui.spinner(ctx, b.spinTheme, Ui.arr(ctx, R.array.theme_entries), st.theme) {
            st.theme = it
            AppCompatDelegate.setDefaultNightMode(
                when (it) { 1 -> AppCompatDelegate.MODE_NIGHT_NO; 2 -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM; else -> AppCompatDelegate.MODE_NIGHT_YES }
            )
        }

        b.btnExport.setOnClickListener { exportLauncher.launch("vertiplay-backup.zip") }
        b.btnImport.setOnClickListener { importLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }
        b.btnAbout.setOnClickListener { startActivity(Intent(ctx, AboutActivity::class.java)) }
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }
}
