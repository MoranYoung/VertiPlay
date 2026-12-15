package dev.vertiplay.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Toast
import dev.vertiplay.R
import dev.vertiplay.shizuku.ShizukuManager

/** Небольшие помощники для UI. */
object Ui {
    fun toast(ctx: Context, res: Int) = Toast.makeText(ctx, res, Toast.LENGTH_SHORT).show()
    fun toast(ctx: Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

    /** Spinner из массива строк; onSel вызывается только при действиях пользователя. */
    fun spinner(ctx: Context, sp: Spinner, items: Array<String>, selected: Int, onSel: ((Int) -> Unit)? = null) {
        val ad = ArrayAdapter(ctx, android.R.layout.simple_spinner_item, items)
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        sp.adapter = ad
        sp.setSelection(selected.coerceIn(0, items.size - 1), false)
        sp.onItemSelectedListener = if (onSel == null) null else object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = onSel(pos)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    fun arr(ctx: Context, id: Int): Array<String> = ctx.resources.getStringArray(id)

    fun seek(sb: SeekBar, progress: Int, onChange: (Int, Boolean) -> Unit, onStop: (() -> Unit)? = null) {
        sb.progress = progress
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) = onChange(p, fromUser)
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) { onStop?.invoke() }
        })
    }

    fun EditText.float(def: Float): Float = text.toString().trim().replace(',', '.').toFloatOrNull() ?: def
    fun EditText.int(def: Int): Int = text.toString().trim().toIntOrNull() ?: def

    fun fmt(v: Float, digits: Int = 3): String = String.format(java.util.Locale.US, "%.${digits}f", v)

    /** Открыть приложение Shizuku (локально, без сети). */
    fun openShizuku(ctx: Context): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(ShizukuManager.SHIZUKU_PKG) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        return true
    }

    fun overlaySettings(ctx: Context) {
        val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    fun batterySettings(ctx: Context) {
        ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun shizukuHintRes(s: ShizukuManager.State): Pair<Int, Int> = when (s) {
        ShizukuManager.State.NOT_INSTALLED -> R.string.sh_not_installed to R.string.sh_not_installed_hint
        ShizukuManager.State.NOT_RUNNING -> R.string.sh_not_running to R.string.sh_not_running_hint
        ShizukuManager.State.PRE_V11 -> R.string.sh_prev11 to R.string.sh_prev11_hint
        ShizukuManager.State.OLD_VERSION -> R.string.sh_old to R.string.sh_old_hint
        ShizukuManager.State.NEED_PERMISSION -> R.string.sh_need_perm to R.string.sh_need_perm_hint
        ShizukuManager.State.DENIED -> R.string.sh_denied to R.string.sh_denied_hint
        ShizukuManager.State.READY -> R.string.sh_ready to R.string.sh_ready_hint
        ShizukuManager.State.BINDING -> R.string.sh_binding to R.string.sh_binding_hint
        ShizukuManager.State.CONNECTED -> R.string.sh_connected to R.string.sh_connected_hint
    }
}
