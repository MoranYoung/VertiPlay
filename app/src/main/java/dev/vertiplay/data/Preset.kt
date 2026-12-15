package dev.vertiplay.data

import org.json.JSONObject
import java.util.UUID

/**
 * Пресет приложения: экран + раскладка + видимость + авто-действия.
 * Поля с null «наследуют» глобальные настройки (Settings).
 */
class Preset(var id: String, var pkg: String, var name: String) {
    var schema = Migrations.CURRENT
    var orientation = 0            // 0 — любая, 1 — портрет, 2 — ландшафт (автовыбор по повороту)
    var screenEnabled = false      // меняет ли пресет разрешение экрана (секция «Экран»)
    var mapperEnabled = true       // работает ли маппер экранных кнопок (секция «Маппер»)
    var cutPx = 0                  // обрезка снизу в пикселях (портретная ориентация)
    var landscapeCut = false       // резать край и в ландшафте
    var compDensity = false        // компенсировать плотность
    var portrait = Layout()
    var landscape = Layout()
    var template = ""
    var gamepadName = ""           // подсказка выбора устройства
    var jitter = false             // лёгкий джиттер ±1 px
    var created = System.currentTimeMillis()
    var updated = created

    // Переопределения (null — наследовать)
    var visMode: Int? = null
    var alpha: Int? = null         // 0..100
    var dnd: Boolean? = null
    var keepAwake: Boolean? = null
    var haptics: Boolean? = null
    var camMul: Float? = null      // множитель чувствительности камеры

    /** Обрезка, которая реально применяется (0, если смена разрешения в пресете выключена). */
    val effectiveCut: Int get() = if (screenEnabled) cutPx else 0

    fun layoutFor(rotation: Int): Layout =
        if (rotation % 2 == 1 && landscape.items.isNotEmpty()) landscape else portrait

    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("schema", schema); o.put("id", id); o.put("pkg", pkg); o.put("name", name)
        o.put("screenEnabled", screenEnabled); o.put("mapperEnabled", mapperEnabled)
        o.put("orientation", orientation); o.put("cutPx", cutPx)
        o.put("landscapeCut", landscapeCut); o.put("compDensity", compDensity)
        o.put("portrait", portrait.toJson()); o.put("landscape", landscape.toJson())
        o.put("template", template); o.put("gamepadName", gamepadName); o.put("jitter", jitter)
        o.put("created", created); o.put("updated", updated)
        visMode?.let { o.put("visMode", it) }
        alpha?.let { o.put("alpha", it) }
        dnd?.let { o.put("dnd", it) }
        keepAwake?.let { o.put("keepAwake", it) }
        haptics?.let { o.put("haptics", it) }
        camMul?.let { o.put("camMul", it.toDouble()) }
        return o
    }

    fun copyAs(newName: String): Preset {
        val p = fromJson(toJson())
        p.id = newId()
        p.name = newName
        p.created = System.currentTimeMillis()
        p.updated = p.created
        return p
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString().substring(0, 12)

        fun fromJson(src: JSONObject): Preset {
            val o = Migrations.migrate(src)
            val p = Preset(o.getString("id"), o.optString("pkg", ""), o.optString("name", "Preset"))
            p.schema = o.optInt("schema", Migrations.CURRENT)
            p.orientation = o.optInt("orientation", 0)
            p.cutPx = o.optInt("cutPx", 0)
            p.screenEnabled = o.optBoolean("screenEnabled", p.cutPx > 0)
            p.mapperEnabled = o.optBoolean("mapperEnabled", true)
            p.landscapeCut = o.optBoolean("landscapeCut", false)
            p.compDensity = o.optBoolean("compDensity", false)
            p.portrait = Layout.fromJson(o.optJSONObject("portrait"))
            p.landscape = Layout.fromJson(o.optJSONObject("landscape"))
            p.template = o.optString("template", "")
            p.gamepadName = o.optString("gamepadName", "")
            p.jitter = o.optBoolean("jitter", false)
            p.created = o.optLong("created", System.currentTimeMillis())
            p.updated = o.optLong("updated", p.created)
            if (o.has("visMode")) p.visMode = o.getInt("visMode")
            if (o.has("alpha")) p.alpha = o.getInt("alpha")
            if (o.has("dnd")) p.dnd = o.getBoolean("dnd")
            if (o.has("keepAwake")) p.keepAwake = o.getBoolean("keepAwake")
            if (o.has("haptics")) p.haptics = o.getBoolean("haptics")
            if (o.has("camMul")) p.camMul = o.getDouble("camMul").toFloat()
            return p
        }
    }
}
