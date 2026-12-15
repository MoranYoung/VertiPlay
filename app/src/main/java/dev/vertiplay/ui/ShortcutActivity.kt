package dev.vertiplay.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import dev.vertiplay.data.Settings
import dev.vertiplay.service.Actions
import dev.vertiplay.service.VertiPlayService

/** Невидимая активность для App Shortcuts: «Сброс экрана», «Пауза маппера», «Последняя игра». */
class ShortcutActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent?.action) {
            "dev.vertiplay.action.RESET" -> Actions.emergencyReset(this)
            "dev.vertiplay.action.PAUSE" -> Actions.togglePause(this)
            "dev.vertiplay.action.LAST_GAME" -> {
                val pkg = Settings.get(this).lastGamePkg
                if (!VertiPlayService.running) VertiPlayService.start(this)
                val i = if (pkg.isNotEmpty()) packageManager.getLaunchIntentForPackage(pkg) else null
                if (i != null) startActivity(i) else startActivity(Intent(this, MainActivity::class.java))
            }
        }
        finish()
    }
}
