package dev.vertiplay.diag

import android.content.Context
import android.util.Log
import dev.vertiplay.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Журнал: кольцевой буфер в памяти + файлы с ротацией (5 × 512 КБ) в приватном каталоге. */
object Logger {
    private const val RING = 2000
    private const val FILE_MAX = 512 * 1024L
    private const val FILES = 5

    private val ring = ArrayDeque<String>()
    private var dir: File? = null
    private val io = Executors.newSingleThreadExecutor()
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "logs").also { it.mkdirs() }
        i("log", "Журнал запущен, версия ${BuildConfig.VERSION_NAME}")
    }

    fun d(tag: String, msg: String) = add('D', tag, msg)
    fun i(tag: String, msg: String) = add('I', tag, msg)
    fun w(tag: String, msg: String) = add('W', tag, msg)
    fun e(tag: String, msg: String) = add('E', tag, msg)

    private fun add(level: Char, tag: String, msg: String) {
        val line = synchronized(fmt) { "${fmt.format(Date())} $level/$tag: $msg" }
        synchronized(ring) {
            if (ring.size >= RING) ring.removeFirst()
            ring.addLast(line)
        }
        if (BuildConfig.DEBUG) Log.println(
            when (level) { 'E' -> Log.ERROR; 'W' -> Log.WARN; 'D' -> Log.DEBUG; else -> Log.INFO }, "VertiPlay/$tag", msg
        )
        val d = dir ?: return
        io.execute { writeFile(d, line) }
    }

    private fun writeFile(d: File, line: String) {
        try {
            val cur = File(d, "log.0")
            if (cur.length() > FILE_MAX) {
                File(d, "log.${FILES - 1}").delete()
                for (k in FILES - 2 downTo 0) {
                    val f = File(d, "log.$k")
                    if (f.exists()) f.renameTo(File(d, "log.${k + 1}"))
                }
            }
            File(d, "log.0").appendText(line + "\n")
        } catch (_: Exception) {
            // журнал не должен ронять приложение
        }
    }

    /** Строки из памяти (последние n). */
    fun lines(n: Int = RING): List<String> = synchronized(ring) {
        val all = ArrayList(ring)
        if (all.size > n) all.subList(all.size - n, all.size).toList() else all
    }

    fun clear() {
        synchronized(ring) { ring.clear() }
        dir?.listFiles()?.forEach { it.delete() }
    }
}
