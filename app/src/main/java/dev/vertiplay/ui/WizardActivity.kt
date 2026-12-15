package dev.vertiplay.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import dev.vertiplay.R
import dev.vertiplay.databinding.ActivityWizardBinding
import dev.vertiplay.databinding.ItemStepBinding
import dev.vertiplay.diag.SelfTest
import dev.vertiplay.shizuku.ShizukuManager

/** Мастер первого запуска + самопроверка (зелёные/красные пункты и подсказки). */
class WizardActivity : AppCompatActivity() {
    private lateinit var b: ActivityWizardBinding
    private lateinit var test: SelfTest
    private val rows = ArrayList<ItemStepBinding>()

    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityWizardBinding.inflate(layoutInflater)
        setContentView(b.root)
        test = SelfTest(this)
        for (s in test.steps) {
            val r = ItemStepBinding.inflate(LayoutInflater.from(this), b.steps, false)
            r.tvStepTitle.setText(s.titleRes)
            r.tvStepDetail.setText(R.string.st_pending)
            b.steps.addView(r.root)
            rows.add(r)
        }
        b.btnOpenShizuku.setOnClickListener { if (!Ui.openShizuku(this)) Ui.toast(this, R.string.sh_not_installed) }
        b.btnPermShizuku.setOnClickListener { ShizukuManager.requestPermission() }
        b.btnPermOverlay.setOnClickListener { Ui.overlaySettings(this) }
        b.btnPermNotif.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        b.btnPermBattery.setOnClickListener { Ui.batterySettings(this) }
        b.btnPermViaShizuku.setOnClickListener {
            ShizukuManager.call("appops set $packageName SYSTEM_ALERT_WINDOW allow") {
                ShizukuManager.call("pm grant $packageName android.permission.POST_NOTIFICATIONS") {
                    Ui.toast(this, R.string.done)
                }
            }
        }
        b.btnRun.setOnClickListener { run() }
    }

    override fun onResume() {
        super.onResume()
        ShizukuManager.refresh()
        ShizukuManager.bind()
    }

    private fun run() {
        b.btnRun.isEnabled = false
        test.run({ render() }, { render(); b.btnRun.isEnabled = true })
    }

    private fun render() {
        for ((i, s) in test.steps.withIndex()) {
            val r = rows[i]
            val mark = when (s.ok) { null -> "…"; true -> "✔"; false -> "✘" }
            val color = when (s.ok) {
                null -> 0xFF9E9E9E.toInt()
                true -> ContextCompat.getColor(this, R.color.vp_ok)
                false -> ContextCompat.getColor(this, R.color.vp_bad)
            }
            r.tvStepTitle.text = "$mark  ${getString(s.titleRes)}"
            r.tvStepTitle.setTextColor(color)
            r.tvStepDetail.text = when (s.ok) {
                false -> getString(s.hintRes) + if (s.detail.isNotEmpty()) "\n(${s.detail})" else ""
                true -> s.detail
                null -> getString(R.string.st_pending)
            }
        }
    }
}
