package dev.vertiplay.data

import android.content.Context
import dev.vertiplay.diag.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Локальное хранилище: один JSON-файл на пресет + profiles.json. Только приватный каталог. */
class JsonStore private constructor(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "presets").also { it.mkdirs() }
    private val profilesFile = File(ctx.filesDir, "profiles.json")
    private var presetCache: MutableMap<String, Preset>? = null
    private var profileCache: MutableMap<String, AppProfile>? = null

    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) {
            f.writeText(text)
            tmp.delete()
        }
    }

    @Synchronized
    private fun loadAll(): MutableMap<String, Preset> {
        presetCache?.let { return it }
        val m = LinkedHashMap<String, Preset>()
        val files = dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()
        for (f in files) {
            try {
                val p = Preset.fromJson(JSONObject(f.readText()))
                m[p.id] = p
            } catch (e: Exception) {
                Logger.w("store", "Пропущен повреждённый пресет ${f.name}: ${e.message}")
            }
        }
        presetCache = m
        return m
    }

    @Synchronized
    fun allPresets(): List<Preset> = loadAll().values.sortedBy { it.created }

    @Synchronized
    fun presets(pkg: String): List<Preset> = loadAll().values.filter { it.pkg == pkg }.sortedBy { it.created }

    @Synchronized
    fun preset(id: String): Preset? = loadAll()[id]

    @Synchronized
    fun save(p: Preset) {
        p.updated = System.currentTimeMillis()
        loadAll()[p.id] = p
        writeAtomic(File(dir, "${p.id}.json"), p.toJson().toString(1))
    }

    @Synchronized
    fun delete(id: String) {
        val p = loadAll().remove(id)
        File(dir, "$id.json").delete()
        if (p != null) {
            val ap = profiles()[p.pkg]
            if (ap != null && ap.activePresetId == id) {
                ap.activePresetId = presets(p.pkg).firstOrNull()?.id ?: ""
                saveProfile(ap)
            }
        }
    }

    @Synchronized
    fun profiles(): MutableMap<String, AppProfile> {
        profileCache?.let { return it }
        val m = LinkedHashMap<String, AppProfile>()
        try {
            if (profilesFile.exists()) {
                val a = JSONArray(profilesFile.readText())
                for (i in 0 until a.length()) {
                    val ap = AppProfile.fromJson(a.getJSONObject(i))
                    m[ap.pkg] = ap
                }
            }
        } catch (e: Exception) {
            Logger.w("store", "profiles.json повреждён: ${e.message}")
        }
        profileCache = m
        return m
    }

    @Synchronized
    fun profile(pkg: String): AppProfile = profiles().getOrPut(pkg) { AppProfile(pkg) }

    @Synchronized
    fun saveProfile(ap: AppProfile) {
        profiles()[ap.pkg] = ap
        val a = JSONArray()
        for (p in profiles().values) a.put(p.toJson())
        writeAtomic(profilesFile, a.toString(1))
    }

    /** Активный пресет пакета с учётом ориентации (автовыбор по повороту). */
    @Synchronized
    fun activePreset(ap: AppProfile, rotation: Int): Preset? {
        val list = presets(ap.pkg)
        if (list.isEmpty()) return null
        val active = list.firstOrNull { it.id == ap.activePresetId } ?: list.first()
        val want = if (rotation % 2 == 1) 2 else 1
        if (active.orientation == 0 || active.orientation == want) return active
        return list.firstOrNull { it.orientation == want } ?: active
    }

    // ---------- Экспорт / импорт (SAF) ----------

    fun exportPresetsZip(out: OutputStream, list: List<Preset>, withSettings: Boolean) {
        ZipOutputStream(out).use { z ->
            for (p in list) {
                z.putNextEntry(ZipEntry("presets/${p.id}.json"))
                z.write(p.toJson().toString(1).toByteArray())
                z.closeEntry()
            }
            if (withSettings) {
                z.putNextEntry(ZipEntry("settings.json"))
                z.write(Settings.get(ctx).toJson().toString(1).toByteArray())
                z.closeEntry()
                val a = JSONArray()
                for (ap in profiles().values) a.put(ap.toJson())
                z.putNextEntry(ZipEntry("profiles.json"))
                z.write(a.toString(1).toByteArray())
                z.closeEntry()
            }
        }
    }

    /** Возвращает число импортированных пресетов. Существующие id получают новый id (без перезаписи). */
    fun importZip(input: InputStream): Int {
        var n = 0
        ZipInputStream(input).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val text = z.readBytes().toString(Charsets.UTF_8)
                try {
                    when {
                        e.name.startsWith("presets/") && e.name.endsWith(".json") -> {
                            n += importPresetJson(text)
                        }
                        e.name == "settings.json" -> Settings.get(ctx).fromJson(JSONObject(text))
                        e.name == "profiles.json" -> {
                            val a = JSONArray(text)
                            for (i in 0 until a.length()) saveProfile(AppProfile.fromJson(a.getJSONObject(i)))
                        }
                    }
                } catch (ex: Exception) {
                    Logger.w("store", "Импорт: пропущен ${e.name}: ${ex.message}")
                }
            }
        }
        return n
    }

    /** Импорт одного пресета (JSON-текст). */
    fun importPresetJson(text: String): Int {
        val p = Preset.fromJson(JSONObject(text))
        if (preset(p.id) != null) p.id = Preset.newId()
        save(p)
        return 1
    }

    companion object {
        @Volatile private var inst: JsonStore? = null
        fun get(ctx: Context): JsonStore =
            inst ?: synchronized(this) { inst ?: JsonStore(ctx.applicationContext).also { inst = it } }
    }
}
