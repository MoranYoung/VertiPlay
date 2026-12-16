package dev.vertiplay.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** Глобальные настройки (SharedPreferences, только локально). */
class Settings private constructor(ctx: Context) {
    val prefs: SharedPreferences = ctx.applicationContext.getSharedPreferences("vertiplay", Context.MODE_PRIVATE)

    private fun b(k: String, d: Boolean) = prefs.getBoolean(k, d)
    private fun i(k: String, d: Int) = prefs.getInt(k, d)
    private fun s(k: String, d: String) = prefs.getString(k, d) ?: d
    private fun pb(k: String, v: Boolean) = prefs.edit().putBoolean(k, v).apply()
    private fun pi(k: String, v: Int) = prefs.edit().putInt(k, v).apply()
    private fun ps(k: String, v: String) = prefs.edit().putString(k, v).apply()

    var floatingEnabled: Boolean get() = b("floating", true); set(v) = pb("floating", v)
    /** 0 — плавающая кнопка, 1 — боковая вкладка слева, 2 — боковая вкладка справа. */
    var floatStyle: Int get() = i("float_style", 0); set(v) = pi("float_style", v)
    /** Прижимать уменьшенную картинку к верху экрана (с пересчётом настоящих касаний). */
    var shiftTop: Boolean get() = b("shift_top", true); set(v) = pb("shift_top", v)
    /** Применять размер экрана последней игры и к самому VertiPlay (интерфейс помещается над контроллером). */
    var applySelfResolution: Boolean get() = b("apply_self_res", false); set(v) = pb("apply_self_res", v)
    var floatSizeDp: Int get() = i("float_size", 48); set(v) = pi("float_size", v)
    var floatAlpha: Int get() = i("float_alpha", 70); set(v) = pi("float_alpha", v)
    var visMode: Int get() = i("vis_mode", Vis.OUTLINE); set(v) = pi("vis_mode", v)
    var visAlpha: Int get() = i("vis_alpha", 60); set(v) = pi("vis_alpha", v)
    var strokeDp: Int get() = i("stroke_dp", 2); set(v) = pi("stroke_dp", v)
    var labelSp: Int get() = i("label_sp", 12); set(v) = pi("label_sp", v)
    var strokeColor: Int get() = i("stroke_color", 0xFF4FC3F7.toInt()); set(v) = pi("stroke_color", v)
    var fillColor: Int get() = i("fill_color", 0xFF4FC3F7.toInt()); set(v) = pi("fill_color", v)
    var edgeInsetDp: Int get() = i("edge_inset", 24); set(v) = pi("edge_inset", v)
    var haptics: Boolean get() = b("haptics", false); set(v) = pb("haptics", v)
    var sound: Boolean get() = b("sound", false); set(v) = pb("sound", v)
    var dnd: Boolean get() = b("dnd", false); set(v) = pb("dnd", v)
    var keepAwake: Boolean get() = b("keep_awake", true); set(v) = pb("keep_awake", v)
    var debounceMs: Int get() = i("debounce", 400); set(v) = pi("debounce", v)
    var tuneThrottleMs: Int get() = i("throttle", 150); set(v) = pi("throttle", v)
    var theme: Int get() = i("theme", 0); set(v) = pi("theme", v) // 0 — тёмная, 1 — светлая, 2 — системная
    var bootStart: Boolean get() = b("boot_start", true); set(v) = pb("boot_start", v)
    var touchViz: Boolean get() = b("touch_viz", false); set(v) = pb("touch_viz", v)
    /** Пока маппер активен, блокировать системную обработку кнопок геймпада (B = «Назад» и т.п.). */
    var blockSystemInput: Boolean get() = b("block_system_input", true); set(v) = pb("block_system_input", v)
    var paused: Boolean get() = b("paused", false); set(v) = pb("paused", v)
    var safeMode: Boolean get() = b("safe_mode", false); set(v) = pb("safe_mode", v)
    var crashCount: Int get() = i("crash_count", 0); set(v) = prefs.edit().putInt("crash_count", v).commit().let { }
    var firstRunDone: Boolean get() = b("first_run", false); set(v) = pb("first_run", v)
    var allHidden: Boolean get() = b("all_hidden", false); set(v) = pb("all_hidden", v)
    var lastGamePkg: String get() = s("last_game", ""); set(v) = ps("last_game", v)
    var floatHiddenUntil: Long get() = prefs.getLong("float_hidden_until", 0L); set(v) = prefs.edit().putLong("float_hidden_until", v).apply()

    // Аварийный сброс экрана (раздел 4.3): флаг и исходные значения
    var resizeActive: Boolean get() = b("resize_active", false); set(v) = prefs.edit().putBoolean("resize_active", v).commit().let { }
    var origSize: String get() = s("orig_size", ""); set(v) = ps("orig_size", v)
    var origDensity: String get() = s("orig_density", ""); set(v) = ps("orig_density", v)

    /** Положение плавающей кнопки (доли экрана) отдельно для пресета и ориентации. */
    fun floatPos(presetId: String, land: Boolean): FloatArray? {
        val v = prefs.getString("fpos_${presetId}_${if (land) 1 else 0}", null) ?: return null
        val p = v.split(",")
        if (p.size != 2) return null
        return floatArrayOf(p[0].toFloatOrNull() ?: return null, p[1].toFloatOrNull() ?: return null)
    }

    fun setFloatPos(presetId: String, land: Boolean, fx: Float, fy: Float) {
        ps("fpos_${presetId}_${if (land) 1 else 0}", "$fx,$fy")
    }

    fun toJson(): JSONObject {
        val o = JSONObject()
        for ((k, v) in prefs.all) {
            if (k.startsWith("fpos_") || k == "resize_active" || k == "orig_size" || k == "orig_density" || k == "crash_count") continue
            when (v) {
                is Boolean, is Int, is Long, is String -> o.put(k, v)
                is Float -> o.put(k, v.toDouble())
            }
        }
        return o
    }

    fun fromJson(o: JSONObject) {
        val e = prefs.edit()
        for (k in o.keys()) {
            when (val v = o.get(k)) {
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
                is Long -> e.putLong(k, v)
                is String -> e.putString(k, v)
            }
        }
        e.apply()
    }

    companion object {
        @Volatile private var inst: Settings? = null
        fun get(ctx: Context): Settings =
            inst ?: synchronized(this) { inst ?: Settings(ctx).also { inst = it } }
    }
}
