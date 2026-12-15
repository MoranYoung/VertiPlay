package dev.vertiplay.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import dev.vertiplay.R
import dev.vertiplay.databinding.ActivityLogBinding
import dev.vertiplay.diag.Logger
import dev.vertiplay.diag.Report

/** Просмотр журнала: уровни, поиск; экспорт только вручную (SAF / «Поделиться»). */
class LogActivity : AppCompatActivity() {
    private lateinit var b: ActivityLogBinding
    private var level = 0
    private var pendingText = ""

    private val saver = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(pendingText.toByteArray()) }
            Ui.toast(this, R.string.export_done)
        } catch (e: Exception) { Ui.toast(this, R.string.error_generic) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityLogBinding.inflate(layoutInflater)
        setContentView(b.root)
        Ui.spinner(this, b.spinLevel, Ui.arr(this, R.array.level_entries), 0) { level = it; render() }
        b.etFilter.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) = render()
        })
        b.btnExport.setOnClickListener { askHide { text -> pendingText = text; saver.launch("vertiplay-log.txt") } }
        b.btnShare.setOnClickListener {
            askHide { text ->
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                startActivity(Intent.createChooser(i, getString(R.string.share)))
            }
        }
        b.btnClear.setOnClickListener { Logger.clear(); render() }
        render()
    }

    private fun filtered(): List<String> {
        val q = b.etFilter.text.toString().trim().lowercase()
        val order = "DIWE"
        return Logger.lines().filter { l ->
            val lv = l.getOrNull(24) ?: 'I'
            order.indexOf(lv) >= level && (q.isEmpty() || l.lowercase().contains(q))
        }
    }

    private fun render() {
        b.tvLog.text = filtered().joinToString("\n")
        b.scroll.post { b.scroll.fullScroll(android.view.View.FOCUS_DOWN) }
    }

    /** Перед экспортом — диалог «скрыть имена пакетов» (замена на хэши). */
    private fun askHide(done: (String) -> Unit) {
        AlertDialog.Builder(this).setTitle(R.string.export_log).setMessage(R.string.hide_pkgs_q)
            .setPositiveButton(R.string.yes) { _, _ -> done(Report.redact(filtered().joinToString("\n"))) }
            .setNegativeButton(R.string.no) { _, _ -> done(filtered().joinToString("\n")) }
            .setNeutralButton(android.R.string.cancel, null).show()
    }
}
