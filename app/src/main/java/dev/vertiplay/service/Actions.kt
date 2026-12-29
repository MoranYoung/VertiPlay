package dev.vertiplay.service

import android.content.Context
import android.content.Intent
import android.widget.Toast
import dev.vertiplay.R
import dev.vertiplay.data.JsonStore
import dev.vertiplay.data.Settings
import dev.vertiplay.diag.Logger
import dev.vertiplay.shizuku.ShizukuManager
import dev.vertiplay.ui.MainActivity

/** Общие действия: пауза, аварийный сброс, смена пресета, открытие приложения. */
object Actions {
    fun setPaused(ctx: Context, paused: Boolean) {
        Settings.get(ctx).paused = paused
        ShizukuManager.async { it.setMapperPaused(paused) }
        VertiPlayService.instance?.refreshNotification()
        Logger.i("action", if (paused) "маппер на паузе" else "маппер продолжен")
    }

    fun togglePause(ctx: Context) = setPaused(ctx, !Settings.get(ctx).paused)

    fun emergencyReset(ctx: Context) {
        Logger.w("action", "АВАРИЙНЫЙ СБРОС ЭКРАНА")
        ShizukuManager.emergencyReset(ctx.applicationContext)
        VertiPlayService.instance?.overlay?.onScreenReset()
    }

    fun openApp(ctx: Context) {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        try {
            ctx.startActivity(i)
        } catch (e: Throwable) {
            // запасной вариант — am start через Shizuku
            ShizukuManager.call("am start -n ${ctx.packageName}/dev.vertiplay.ui.MainActivity") { }
        }
    }

    /**
     * Закрыть запущенную игру (am force-stop через Shizuku) и вернуться в VertiPlay.
     * Если закрывать нечего (нет игры/нет Shizuku) — просто открывает VertiPlay.
     */
    fun closeGameAndOpenApp(ctx: Context, gamePkg: String) {
        val pkg = gamePkg.ifEmpty { ShizukuManager.rulePkg }.ifEmpty { ShizukuManager.fgPkg }
        val ok = pkg.isNotEmpty() && pkg != ctx.packageName && Regex("[A-Za-z0-9._]+").matches(pkg)
        if (!ok || !ShizukuManager.isConnected) { openApp(ctx); return }
        Logger.i("action", "закрыть игру $pkg и вернуться в VertiPlay")
        // Сначала возвращаем VertiPlay на передний план, затем останавливаем игру — экран не мигает рабочим столом
        openApp(ctx)
        val app = ctx.applicationContext
        ShizukuManager.call("am force-stop $pkg") { out ->
            if (out.isNotBlank()) {
                Logger.e("action", "force-stop $pkg: ${out.trim()}")
                Toast.makeText(app, R.string.close_game_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun nextPreset(ctx: Context) {
        val pkg = ShizukuManager.rulePkg
        if (pkg.isEmpty()) return
        val store = JsonStore.get(ctx)
        val list = store.presets(pkg)
        if (list.size < 2) return
        val ap = store.profile(pkg)
        val idx = list.indexOfFirst { it.id == ap.activePresetId }
        ap.activePresetId = list[(idx + 1) % list.size].id
        store.saveProfile(ap)
        ProfileSync.pushAll(ctx)
        VertiPlayService.instance?.overlay?.reloadPreset()
    }

    fun selectPreset(ctx: Context, presetId: String) {
        val pkg = ShizukuManager.rulePkg
        if (pkg.isEmpty()) return
        val store = JsonStore.get(ctx)
        val ap = store.profile(pkg)
        ap.activePresetId = presetId
        store.saveProfile(ap)
        ProfileSync.pushAll(ctx)
        VertiPlayService.instance?.overlay?.reloadPreset()
    }
}
