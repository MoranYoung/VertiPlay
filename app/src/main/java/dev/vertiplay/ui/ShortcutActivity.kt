package dev.vertiplay.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.appcompat.app.AppCompatActivity
import dev.vertiplay.data.Settings
import dev.vertiplay.service.VertiPlayService
import dev.vertiplay.shizuku.ShizukuManager

/**
 * Невидимая активность для App Shortcut «Последняя игра»: запускает игру так же, как кнопка «Играть», —
 * с маппером и размером экрана из пресета.
 */
class ShortcutActivity : AppCompatActivity() {
    private val main = Handler(Looper.getMainLooper())
    private var deadline = 0L

    private val launchWhenReady = object : Runnable {
        override fun run() {
            // После холодного старта приложения Shizuku и сервис поднимаются не мгновенно: ждём их,
            // иначе игра откроется раньше, чем маппер получит правила
            val ready = ShizukuManager.isConnected && VertiPlayService.running
            if (!ready && SystemClock.elapsedRealtime() < deadline) {
                ShizukuManager.refresh()
                ShizukuManager.bind()
                main.postDelayed(this, 150)
                return
            }
            val pkg = Settings.get(this@ShortcutActivity).lastGamePkg
            if (pkg.isEmpty() || !GameLauncher.launch(this@ShortcutActivity, pkg)) openApp()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = Settings.get(this).lastGamePkg
        if (intent?.action != "dev.vertiplay.action.LAST_GAME" || pkg.isEmpty()) {
            openApp()
            finish()
            return
        }
        if (!VertiPlayService.running) {
            try { VertiPlayService.start(this) } catch (_: Throwable) { }
        }
        deadline = SystemClock.elapsedRealtime() + 6000
        main.post(launchWhenReady)
    }

    override fun onDestroy() {
        main.removeCallbacks(launchWhenReady)
        super.onDestroy()
    }

    private fun openApp() = startActivity(Intent(this, MainActivity::class.java))
}
