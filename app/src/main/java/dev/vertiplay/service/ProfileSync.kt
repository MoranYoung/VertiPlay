package dev.vertiplay.service

import android.content.Context
import dev.vertiplay.data.JsonStore
import dev.vertiplay.data.Settings
import dev.vertiplay.diag.Logger
import dev.vertiplay.shizuku.ShizukuManager
import org.json.JSONArray
import org.json.JSONObject

/** Отправка в UserService правил (включённые приложения + активный пресет) и состояния экрана. */
object ProfileSync {
    fun buildRules(ctx: Context): String {
        val store = JsonStore.get(ctx)
        val st = Settings.get(ctx)
        val rot = DisplayUtil.rotation(ctx)
        val arr = JSONArray()
        var selfRule: Triple<String, dev.vertiplay.data.Preset, Boolean>? = null
        for (ap in store.profiles().values.toList()) {
            if (!ap.enabled) continue
            val p = store.activePreset(ap, rot) ?: continue
            arr.put(
                JSONObject()
                    .put("pkg", ap.pkg).put("cut", p.effectiveCut).put("landCut", p.landscapeCut)
                    .put("comp", p.compDensity).put("dnd", p.dnd ?: st.dnd)
                    .put("mapper", p.mapperEnabled).put("shift", st.shiftTop)
                    .put("preset", p.toJson())
            )
            if (st.applySelfResolution && ap.pkg == st.lastGamePkg && ap.pkg != ctx.packageName) selfRule = Triple(ap.pkg, p, st.shiftTop)
        }
        // Опция «применять разрешение к самому VertiPlay»: правило для нашего пакета повторяет размер экрана
        // последней игры (без маппера), поэтому при переключении «игра → VertiPlay» экран не прыгает.
        val sr = selfRule
        if (st.applySelfResolution && st.selfCutMode == 1) {
            // Своя обрезка VertiPlay: доля физической высоты (по умолчанию 37 %), не зависит от пресетов игр
            val cut = (DisplayUtil.physHeight(ctx) * st.selfCutPermille / 1000f).toInt()
            val p = dev.vertiplay.data.Preset(dev.vertiplay.data.Preset.newId(), ctx.packageName, "VertiPlay")
            p.screenEnabled = cut > 0; p.mapperEnabled = false; p.cutPx = cut
            arr.put(
                JSONObject()
                    .put("pkg", ctx.packageName).put("cut", p.effectiveCut).put("landCut", false)
                    .put("comp", false).put("dnd", false)
                    .put("mapper", false).put("shift", st.shiftTop)
                    .put("preset", p.toJson())
            )
        } else if (sr != null) {
            val p = sr.second
            arr.put(
                JSONObject()
                    .put("pkg", ctx.packageName).put("cut", p.effectiveCut).put("landCut", p.landscapeCut)
                    .put("comp", p.compDensity).put("dnd", false)
                    .put("mapper", false).put("shift", sr.third)
                    .put("preset", p.toJson())
            )
        }
        return arr.toString()
    }

    /** Вызывать из любого потока (сам уходит в фон). */
    fun pushAll(ctx: Context) {
        val app = ctx.applicationContext
        ShizukuManager.async { s ->
            val st = Settings.get(app)
            val rot = DisplayUtil.rotation(app)
            val size = DisplayUtil.size(app)
            s.setSafeMode(st.safeMode)
            s.setMapperPaused(st.paused)
            s.setBlockSystemInput(st.blockSystemInput)
            s.setScreenState(rot, size[0], size[1])
            s.setInteractive(isInteractive(app))
            s.setWatchRules(buildRules(app), st.debounceMs)
            Logger.d("sync", "правила отправлены")
        }
    }

    fun isInteractive(ctx: Context): Boolean = try {
        ctx.getSystemService(android.os.PowerManager::class.java).isInteractive
    } catch (_: Throwable) { true }

    fun pushScreen(ctx: Context) {
        val app = ctx.applicationContext
        ShizukuManager.async { s ->
            val size = DisplayUtil.size(app)
            s.setScreenState(DisplayUtil.rotation(app), size[0], size[1])
        }
    }
}
