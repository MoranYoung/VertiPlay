package dev.vertiplay.data

import org.json.JSONArray
import org.json.JSONObject

/** Типы привязок (раздел 6.2). Числовые id зафиксированы — они пишутся в JSON. */
enum class BindType(val id: Int) {
    HOLD(0), TAP(1), TOGGLE(2), TURBO(3), STICK(4), CAMERA(5), DPAD(6),
    TRIGGER(7), SWIPE(8), MACRO(9), LAYER(10), SPECIAL(11);

    companion object {
        fun of(id: Int): BindType = entries.firstOrNull { it.id == id } ?: HOLD
    }
}

/** Специальные действия приложения. */
object Special {
    const val NONE = 0
    const val PAUSE = 1
    const val TOGGLE_VIS = 2
    const val NEXT_PRESET = 3
    const val RESET_SCREEN = 4
    const val OPEN_APP = 5
    const val SCREENSHOT = 6
    const val SHOW_ZONES = 7
    val ALL = intArrayOf(PAUSE, TOGGLE_VIS, NEXT_PRESET, RESET_SCREEN, OPEN_APP, SCREENSHOT, SHOW_ZONES)
}

/** Режимы видимости экранных кнопок (раздел 6.5). */
object Vis {
    const val INHERIT = -1
    const val HIDDEN = 0
    const val OUTLINE = 1
    const val FILLED = 2
    const val FLASH = 3
    const val EDIT_ONLY = 4
}

/** Одна привязка «кнопка/ось геймпада → касание на экране». Координаты нормализованы (0..1). */
class Binding(var id: Int, var type: BindType) {
    var label = ""
    var src = 0          // основной источник (кнопка / ось X / «вверх»)
    var src2 = 0         // ось Y / «вниз»
    var src3 = 0         // «влево»
    var src4 = 0         // «вправо»
    var x = 0.5f
    var y = 0.5f
    var x2 = 0.5f        // вторая точка (SWIPE)
    var y2 = 0.3f
    var r = 0.07f        // радиус как доля меньшей стороны экрана
    var hz = 10f         // частота турбо
    var durMs = 120      // длительность TAP/SWIPE
    var dead = 0.15f     // мёртвая зона
    var curve = 0        // 0 — линейная, 1 — экспоненциальная, 2 — мягкая (корень)
    var sensX = 1f
    var sensY = 1f
    var accel = 0f
    var invX = false
    var invY = false
    var hold = false     // STICK: держать палец при возврате в центр
    var threshold = 0.5f // TRIGGER: порог срабатывания
    var layer = -1       // -1 — все слои, иначе номер слоя 0..3
    var layerTarget = 0  // LAYER: какой слой включает
    var special = 0
    var macro = ""       // "T x y ms; W ms; S x1 y1 x2 y2 ms"
    var loop = false
    var vis = Vis.INHERIT
    var group = 0
    /** DPAD: 0 — каждое направление отдельным пальцем (кнопки), 1 — один палец-«джойстик» (диагонали складываются). */
    var dpadMode = 0
    // Точки D-pad: вверх, вниз, влево, вправо (x,y)
    var dpad = floatArrayOf(0.15f, 0.55f, 0.15f, 0.75f, 0.05f, 0.65f, 0.25f, 0.65f)

    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("id", id); o.put("type", type.id); o.put("label", label)
        o.put("src", src); o.put("src2", src2); o.put("src3", src3); o.put("src4", src4)
        o.put("x", x.toDouble()); o.put("y", y.toDouble())
        o.put("x2", x2.toDouble()); o.put("y2", y2.toDouble()); o.put("r", r.toDouble())
        o.put("hz", hz.toDouble()); o.put("durMs", durMs); o.put("dead", dead.toDouble())
        o.put("curve", curve); o.put("sensX", sensX.toDouble()); o.put("sensY", sensY.toDouble())
        o.put("accel", accel.toDouble()); o.put("invX", invX); o.put("invY", invY)
        o.put("hold", hold); o.put("threshold", threshold.toDouble())
        o.put("layer", layer); o.put("layerTarget", layerTarget); o.put("special", special)
        o.put("macro", macro); o.put("loop", loop); o.put("vis", vis); o.put("group", group); o.put("dpadMode", dpadMode)
        val a = JSONArray()
        for (v in dpad) a.put(v.toDouble())
        o.put("dpad", a)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): Binding {
            val b = Binding(o.optInt("id", 0), BindType.of(o.optInt("type", 0)))
            b.label = o.optString("label", "")
            b.src = o.optInt("src", 0); b.src2 = o.optInt("src2", 0)
            b.src3 = o.optInt("src3", 0); b.src4 = o.optInt("src4", 0)
            b.x = o.optDouble("x", 0.5).toFloat(); b.y = o.optDouble("y", 0.5).toFloat()
            b.x2 = o.optDouble("x2", 0.5).toFloat(); b.y2 = o.optDouble("y2", 0.3).toFloat()
            b.r = o.optDouble("r", 0.07).toFloat()
            b.hz = o.optDouble("hz", 10.0).toFloat(); b.durMs = o.optInt("durMs", 120)
            b.dead = o.optDouble("dead", 0.15).toFloat(); b.curve = o.optInt("curve", 0)
            b.sensX = o.optDouble("sensX", 1.0).toFloat(); b.sensY = o.optDouble("sensY", 1.0).toFloat()
            b.accel = o.optDouble("accel", 0.0).toFloat()
            b.invX = o.optBoolean("invX", false); b.invY = o.optBoolean("invY", false)
            b.hold = o.optBoolean("hold", false)
            b.threshold = o.optDouble("threshold", 0.5).toFloat()
            b.layer = o.optInt("layer", -1); b.layerTarget = o.optInt("layerTarget", 0)
            b.special = o.optInt("special", 0); b.macro = o.optString("macro", "")
            b.loop = o.optBoolean("loop", false); b.vis = o.optInt("vis", Vis.INHERIT)
            b.group = o.optInt("group", 0); b.dpadMode = o.optInt("dpadMode", 0)
            val a = o.optJSONArray("dpad")
            if (a != null && a.length() >= 8) {
                for (i in 0 until 8) b.dpad[i] = a.optDouble(i, 0.5).toFloat()
            }
            return b
        }
    }
}

/** Раскладка (набор привязок) для одной ориентации. */
class Layout {
    val items = ArrayList<Binding>()

    fun nextId(): Int = (items.maxOfOrNull { it.id } ?: 0) + 1

    fun toJson(): JSONObject {
        val a = JSONArray()
        for (b in items) a.put(b.toJson())
        return JSONObject().put("bindings", a)
    }

    /** Снимок для undo/redo. */
    fun snapshot(): String = toJson().toString()

    fun restore(s: String) {
        items.clear()
        val a = JSONObject(s).optJSONArray("bindings") ?: return
        for (i in 0 until a.length()) items.add(Binding.fromJson(a.getJSONObject(i)))
    }

    companion object {
        fun fromJson(o: JSONObject?): Layout {
            val l = Layout()
            val a = o?.optJSONArray("bindings") ?: return l
            for (i in 0 until a.length()) l.items.add(Binding.fromJson(a.getJSONObject(i)))
            return l
        }
    }
}

/** Профиль приложения: включено ли и какой пресет активен. */
class AppProfile(val pkg: String) {
    var enabled = false
    var activePresetId = ""

    fun toJson(): JSONObject =
        JSONObject().put("pkg", pkg).put("enabled", enabled).put("active", activePresetId)

    companion object {
        fun fromJson(o: JSONObject): AppProfile {
            val p = AppProfile(o.getString("pkg"))
            p.enabled = o.optBoolean("enabled", false)
            p.activePresetId = o.optString("active", "")
            return p
        }
    }
}
