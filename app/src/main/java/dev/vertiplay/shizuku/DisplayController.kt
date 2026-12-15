package dev.vertiplay.shizuku

import org.json.JSONObject

/** Изменение размера экрана через wm size / wm density (раздел 4). Выполняется в UserService. */
class DisplayController {
    var physW = 0; var physH = 0
    var ovW = 0; var ovH = 0
    var physDpi = 0; var ovDpi = 0
    private var origSize: String? = null     // исходный override ("WxH") или null — тогда reset
    private var origDensity: String? = null
    var applied = false
        private set
    var experimentalOverscan = false
        private set

    fun read(): Boolean {
        val s = Shell.run("wm size", 3000)
        val d = Shell.run("wm density", 3000)
        val ph = Regex("Physical size:\\s*(\\d+)x(\\d+)").find(s.out)
        val ov = Regex("Override size:\\s*(\\d+)x(\\d+)").find(s.out)
        if (ph != null) { physW = ph.groupValues[1].toInt(); physH = ph.groupValues[2].toInt() }
        ovW = 0; ovH = 0
        if (ov != null) { ovW = ov.groupValues[1].toInt(); ovH = ov.groupValues[2].toInt() }
        val pd = Regex("Physical density:\\s*(\\d+)").find(d.out)
        val od = Regex("Override density:\\s*(\\d+)").find(d.out)
        if (pd != null) physDpi = pd.groupValues[1].toInt()
        ovDpi = od?.groupValues?.get(1)?.toInt() ?: 0
        return physW > 0 && physH > 0
    }

    /** Размер дисплея с учётом поворота (для пересчёта координат касаний). */
    fun logical(rotation: Int): IntArray {
        val w = if (ovW > 0) ovW else physW
        val h = if (ovH > 0) ovH else physH
        return if (rotation % 2 == 1) intArrayOf(h, w) else intArrayOf(w, h)
    }

    /** Обрезка снизу: wm size WxH' (H' = H − cut, минимум 50 %). Возвращает текст ошибки или null. */
    fun applyCut(cutPx: Int, comp: Boolean): String? {
        if (physW == 0 && !read()) return "Не удалось прочитать wm size"
        if (!applied) {
            origSize = if (ovW > 0) "${ovW}x$ovH" else null
            origDensity = if (ovDpi > 0) ovDpi.toString() else null
        }
        val cut = cutPx.coerceIn(0, physH / 2)
        val nh = physH - cut
        val r = Shell.run("wm size ${physW}x$nh", 5000)
        val bad = !r.ok || r.out.contains("Error", true) || r.out.contains("Unknown", true)
        if (bad) {
            // Запасной вариант: wm overscan (экспериментально)
            val o = Shell.run("wm overscan 0,0,0,$cut", 5000)
            if (!o.ok || o.out.contains("Error", true) || o.out.contains("Unknown", true)) {
                return "wm size недоступен (${r.out.trim().take(120)}), wm overscan тоже"
            }
            experimentalOverscan = true
        } else {
            experimentalOverscan = false
        }
        applied = true
        offsetAt = 0
        if (comp && physDpi > 0) {
            val nd = (physDpi.toLong() * nh / physH).toInt().coerceAtLeast(120)
            Shell.run("wm density $nd", 4000)
        } else if (ovDpi > 0 || origDensity != null) {
            // плотность не трогаем, но если ранее меняли — вернуть
            restoreDensity()
        }
        read()
        return null
    }

    private fun restoreDensity() {
        val od = origDensity
        if (od != null) Shell.run("wm density $od", 4000) else Shell.run("wm density reset", 4000)
    }

    /** Возврат исходного размера (сохранённый override или reset). */
    fun restore() {
        if (!applied) return
        val o = origSize
        if (o != null) Shell.run("wm size $o", 5000) else Shell.run("wm size reset", 5000)
        if (experimentalOverscan) Shell.run("wm overscan reset", 3000)
        restoreDensity()
        applied = false
        offsetAt = 0
        experimentalOverscan = false
        read()
    }

    /** Аварийный сброс: безусловно. */
    fun emergency() {
        Shell.run("wm size reset", 5000)
        Shell.run("wm density reset", 5000)
        Shell.run("wm overscan reset", 3000)
        applied = false
        experimentalOverscan = false
        read()
    }

    private var offsetCache = ""
    private var offsetAt = 0L

    /**
     * Смещение картинки, которое система применила к уменьшенному дисплею (LogicalDisplay.mDisplayOffsetX/Y).
     * Если Y > 0 — Android центрирует картинку, и зона касаний сдвинута вместе с ней; на части прошивок
     * картинка при этом прижимается к верху, а сенсор остаётся «центрированным» — отсюда мёртвая зона сверху.
     * Результат кэшируется на 5 с (dumpsys display тяжёлый).
     */
    fun probeOffset(): String {
        val now = System.currentTimeMillis()
        if (now - offsetAt < 5000 && offsetCache.isNotEmpty()) return offsetCache
        val r = Shell.run("dumpsys display | grep -E 'mDisplayOffset|mCurrentDisplayRect|mCurrentLayerStackRect' | head -n 8", 4000)
        val x = Regex("mDisplayOffsetX=(-?\\d+)").find(r.out)?.groupValues?.get(1)
        val y = Regex("mDisplayOffsetY=(-?\\d+)").find(r.out)?.groupValues?.get(1)
        val rect = Regex("mCurrentDisplayRect=Rect\\(([^)]*)\\)").find(r.out)?.groupValues?.get(1)
        offsetCache = buildString {
            append("x=").append(x ?: "?").append(" y=").append(y ?: "?")
            if (rect != null) append(" rect=").append(rect)
        }
        offsetAt = now
        return offsetCache
    }

    fun hasOverscan(): Boolean = Shell.run("wm help 2>&1 | grep -c overscan", 2000).out.trim().toIntOrNull()?.let { it > 0 } ?: false

    fun toJson(): JSONObject = JSONObject()
        .put("physW", physW).put("physH", physH).put("ovW", ovW).put("ovH", ovH)
        .put("physDpi", physDpi).put("ovDpi", ovDpi).put("applied", applied)
        .put("overscanFallback", experimentalOverscan).put("hasOverscan", hasOverscan())
}
