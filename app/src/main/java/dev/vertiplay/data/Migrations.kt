package dev.vertiplay.data

import org.json.JSONObject

/** Миграции схемы JSON пресетов. Каждый шаг поднимает версию на единицу. */
object Migrations {
    const val CURRENT = 3

    fun migrate(src: JSONObject): JSONObject {
        var v = src.optInt("schema", 0)
        if (v > CURRENT) return src // файл из более новой версии — читаем как есть
        while (v < CURRENT) {
            when (v) {
                0 -> { // v0 -> v1: поле "cut" переименовано в "cutPx", id обязателен
                    if (src.has("cut") && !src.has("cutPx")) src.put("cutPx", src.optInt("cut", 0))
                    if (!src.has("id")) src.put("id", Preset.newId())
                }
                1 -> { // v1 -> v2: единый ключ "orientation" вместо булевого "autoOrientation"
                    if (src.has("autoOrientation") && !src.has("orientation")) {
                        src.put("orientation", 0)
                    }
                }
                2 -> { // v2 -> v3: секции «Экран» и «Маппер» включаются независимо
                    if (!src.has("screenEnabled")) src.put("screenEnabled", src.optInt("cutPx", 0) > 0)
                    if (!src.has("mapperEnabled")) src.put("mapperEnabled", true)
                }
            }
            v++
            src.put("schema", v)
        }
        return src
    }
}
