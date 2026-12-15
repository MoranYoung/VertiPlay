package dev.vertiplay.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import dev.vertiplay.R
import dev.vertiplay.data.Settings
import dev.vertiplay.databinding.ActivityMainBinding
import dev.vertiplay.service.VertiPlayService
import dev.vertiplay.shizuku.ShizukuManager

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding

    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        val st = Settings.get(this)

        b.bottomNav.setOnItemSelectedListener { item ->
            show(item.itemId)
            true
        }
        if (savedInstanceState == null) {
            b.bottomNav.selectedItemId = R.id.nav_dashboard
            if (intent?.action == "android.service.quicksettings.action.QS_TILE_PREFERENCES") {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!st.firstRunDone) {
            st.firstRunDone = true
            startActivity(Intent(this, WizardActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        ShizukuManager.refresh()
        ShizukuManager.bind()
        // Маппер больше не запускается кнопкой: сервис поднимается сам и сам включает/выключает
        // экран и кнопки по приложению на переднем плане.
        if (!VertiPlayService.running && !Settings.get(this).safeMode) {
            try { VertiPlayService.start(this) } catch (_: Throwable) { }
        }
    }

    private fun show(id: Int) {
        val f: Fragment = when (id) {
            R.id.nav_apps -> AppsFragment()
            R.id.nav_gamepad -> GamepadTestFragment()
            R.id.nav_diag -> DiagnosticsFragment()
            else -> DashboardFragment()
        }
        supportFragmentManager.beginTransaction().replace(R.id.container, f).commit()
    }
}
