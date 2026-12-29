package dev.vertiplay.ui

import android.content.Context
import android.content.Intent
import dev.vertiplay.R
import dev.vertiplay.data.JsonStore
import dev.vertiplay.data.Settings
import dev.vertiplay.diag.Logger
import dev.vertiplay.service.ProfileSync
import dev.vertiplay.service.VertiPlayService
import dev.vertiplay.shizuku.ShizukuManager

/** Запуск игры прямо из VertiPlay: включает приложение в маппере, активирует пресет и открывает игру. */
object GameLauncher {
    fun canLaunch(ctx: Context, pkg: String): Boolean =
        ctx.packageManager.getLaunchIntentForPackage(pkg) != null

    /**
     * @param presetId пресет, который нужно активировать перед запуском (null — оставить активный)
     * @return false, если у приложения нет launcher-активити
     */
    fun launch(ctx: Context, pkg: String, presetId: String? = null): Boolean {
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            Ui.toast(ctx, R.string.launch_failed)
            return false
        }
        val store = JsonStore.get(ctx)
        val ap = store.profile(pkg)
        if (presetId != null) ap.activePresetId = presetId
        ap.enabled = true // без правила сервис не применит ни экран, ни маппер
        store.saveProfile(ap)

        if (!VertiPlayService.running) {
            try { VertiPlayService.start(ctx) } catch (e: Throwable) { Logger.e("launch", "service: ${e.message}") }
        }
        if (!ShizukuManager.isConnected) Ui.toast(ctx, R.string.launch_no_service)
        Settings.get(ctx).lastGamePkg = pkg
        ProfileSync.pushAll(ctx)

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            ctx.startActivity(intent)
            Logger.i("launch", "запуск $pkg, пресет=${presetId ?: ap.activePresetId}")
            true
        } catch (e: Throwable) {
            Logger.e("launch", "startActivity: ${e.message}")
            Ui.toast(ctx, R.string.launch_failed)
            false
        }
    }
}
