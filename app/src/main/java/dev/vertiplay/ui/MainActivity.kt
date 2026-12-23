package dev.vertiplay.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import android.hardware.input.InputManager
import android.view.KeyEvent
import android.view.View
import androidx.fragment.app.Fragment
import dev.vertiplay.R
import dev.vertiplay.data.Settings
import dev.vertiplay.databinding.ActivityMainBinding
import dev.vertiplay.service.VertiPlayService
import dev.vertiplay.shizuku.ShizukuManager

class MainActivity : PadActivity(), InputManager.InputDeviceListener {
    private lateinit var b: ActivityMainBinding

    private val tabs = intArrayOf(R.id.nav_dashboard, R.id.nav_apps, R.id.nav_gamepad, R.id.nav_diag)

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
        b.padHintL1.setOnClickListener { switchTab(-1) }
        b.padHintR1.setOnClickListener { switchTab(+1) }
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

    override fun onStart() {
        super.onStart()
        getSystemService(InputManager::class.java)?.registerInputDeviceListener(this, null)
        updatePadHints()
    }

    override fun onStop() {
        getSystemService(InputManager::class.java)?.unregisterInputDeviceListener(this)
        super.onStop()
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
        supportFragmentManager.beginTransaction().replace(R.id.container, f).runOnCommit { updatePadHints() }.commit()
    }

    // ---------------- управление геймпадом ----------------

    private val currentScreen: PadScreen? get() = supportFragmentManager.findFragmentById(R.id.container) as? PadScreen

    /** L1/R1 — вкладки, SELECT — настройки, START — главное действие вкладки, B — на главную. */
    override fun padKeys(): Set<Int> = setOf(
        KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
        KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_B
    )

    /** На вкладке «Геймпад» нажатия всё равно должны попадать в диагностику. */
    override fun padPassThrough(): Boolean = b.bottomNav.selectedItemId == R.id.nav_gamepad

    override fun onPadKey(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_L1 -> switchTab(-1)
            KeyEvent.KEYCODE_BUTTON_R1 -> switchTab(+1)
            KeyEvent.KEYCODE_BUTTON_SELECT -> startActivity(Intent(this, SettingsActivity::class.java))
            KeyEvent.KEYCODE_BUTTON_START -> currentScreen?.onPadPrimary()
            KeyEvent.KEYCODE_BUTTON_B ->
                if (b.bottomNav.selectedItemId != R.id.nav_dashboard) b.bottomNav.selectedItemId = R.id.nav_dashboard
        }
        return true
    }

    private fun switchTab(dir: Int) {
        val i = tabs.indexOf(b.bottomNav.selectedItemId).coerceAtLeast(0)
        b.bottomNav.selectedItemId = tabs[(i + dir + tabs.size) % tabs.size]
    }

    /** Показываем подсказки (какая кнопка геймпада что делает), только пока геймпад подключён. */
    fun updatePadHints() {
        if (!::b.isInitialized) return
        val on = PadInfo.connected()
        val v = if (on) View.VISIBLE else View.GONE
        b.padHintBar.visibility = v
        b.padHintL1.visibility = v
        b.padHintR1.visibility = v
        val label = currentScreen?.padPrimaryLabel() ?: 0
        b.padHintPrimaryChip.visibility = if (label != 0) View.VISIBLE else View.GONE
        b.padHintPrimary.visibility = if (label != 0) View.VISIBLE else View.GONE
        if (label != 0) b.padHintPrimary.setText(label)
        currentScreen?.onPadConnection(on)
    }

    override fun onInputDeviceAdded(deviceId: Int) { b.root.post { updatePadHints() } }
    override fun onInputDeviceRemoved(deviceId: Int) { b.root.post { updatePadHints() } }
    override fun onInputDeviceChanged(deviceId: Int) { b.root.post { updatePadHints() } }
}
