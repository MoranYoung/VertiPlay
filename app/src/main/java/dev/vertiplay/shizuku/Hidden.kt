package dev.vertiplay.shizuku

import android.os.Build
import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Method

/** Безопасные хелперы для скрытых API + отметки «метод X недоступен на Android N» для диагностики. */
object Hidden {
    private val notes = ArrayList<String>()

    @Volatile
    private var bypassed = false

    /** Снимает ограничения скрытых API (в обоих процессах до любой рефлексии). */
    fun bypass() {
        if (bypassed) return
        bypassed = true
        try {
            HiddenApiBypass.addHiddenApiExemptions("")
        } catch (e: Throwable) {
            note("HiddenApiBypass: ${e.javaClass.simpleName}")
        }
    }

    @Synchronized
    fun note(what: String) {
        val s = "$what недоступен на Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        if (!notes.contains(s)) {
            notes.add(s)
            Log.w("VertiPlay", s)
        }
    }

    @Synchronized
    fun notes(): List<String> = ArrayList(notes)

    /** Поиск метода по списку имён (разные версии Android называют по-разному). */
    fun findMethod(cls: Class<*>, names: Array<String>, vararg params: Class<*>?): Method? {
        for (n in names) {
            try {
                return cls.getMethod(n, *params)
            } catch (_: NoSuchMethodException) {
                // пробуем следующее имя
            } catch (_: Throwable) {
                // пробуем следующее имя
            }
        }
        note("${cls.simpleName}.${names.joinToString("/")}")
        return null
    }

    fun getService(name: String): android.os.IBinder? {
        return try {
            val sm = Class.forName("android.os.ServiceManager")
            sm.getMethod("getService", String::class.java).invoke(null, name) as? android.os.IBinder
        } catch (e: Throwable) {
            note("ServiceManager.getService($name)")
            null
        }
    }

    fun asInterface(stubClass: String, binder: android.os.IBinder): Any? {
        return try {
            Class.forName(stubClass).getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
        } catch (e: Throwable) {
            note("$stubClass.asInterface")
            null
        }
    }
}
