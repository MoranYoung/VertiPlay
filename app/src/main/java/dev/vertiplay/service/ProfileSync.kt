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
