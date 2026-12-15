package dev.vertiplay.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.vertiplay.data.Settings
import dev.vertiplay.diag.Logger

/**
 * После перезагрузки: если экран остался изменённым — сбросить (когда появится binder Shizuku);
 * при включённой опции — запустить сервис. Интернет для этого не нужен.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val st = Settings.get(context)
        Logger.i("boot", "BOOT_COMPLETED, resizeActive=${st.resizeActive}")
        if (st.resizeActive || st.bootStart) {
            try {
                VertiPlayService.start(context, VertiPlayService.ACTION_BOOT)
            } catch (e: Throwable) {
                Logger.e("boot", "не удалось запустить сервис: ${e.message}")
            }
        }
    }
}
