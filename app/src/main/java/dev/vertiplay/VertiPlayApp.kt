package dev.vertiplay

import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatDelegate
import com.google.android.material.color.DynamicColors
import dev.vertiplay.data.Settings
import dev.vertiplay.diag.Logger
import dev.vertiplay.shizuku.Hidden
import dev.vertiplay.shizuku.ShizukuManager

class VertiPlayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Hidden.bypass()
        Logger.init(this)
        val st = Settings.get(this)

        // Безопасный режим: автоматически после 2 аварийных завершений подряд
        if (st.crashCount >= 2) {
            st.safeMode = true
            st.crashCount = 0
            Logger.w("app", "Два аварийных завершения подряд — включён безопасный режим")
        }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                st.crashCount = st.crashCount + 1
                Logger.e("crash", "${t.name}: ${e.stackTraceToString().take(1500)}")
            } catch (_: Throwable) {
                // не мешаем штатной обработке
            }
            prev?.uncaughtException(t, e)
        }
        // Стабильная работа 30 с — считаем запуск успешным
        Handler(Looper.getMainLooper()).postDelayed({ st.crashCount = 0 }, 30_000)

        AppCompatDelegate.setDefaultNightMode(
            when (st.theme) {
                1 -> AppCompatDelegate.MODE_NIGHT_NO
                2 -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                else -> AppCompatDelegate.MODE_NIGHT_YES
            }
        )
        DynamicColors.applyToActivitiesIfAvailable(this)
        ShizukuManager.init(this)
    }
}
