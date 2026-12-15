package dev.vertiplay.diag

import android.content.Context
import android.os.Build
import dev.vertiplay.BuildConfig
import dev.vertiplay.data.Settings
import dev.vertiplay.service.DisplayUtil
import dev.vertiplay.shizuku.ShizukuManager
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Отчёт о проблеме и «обезличивание» имён пакетов перед ручным экспортом. */
object Report {
    private val pkgRe = Regex("\\b[a-z][a-z0-9_]*(\\.[a-z0-9_]+){2,}\\b")
    private val keep = arrayOf("dev.vertiplay", "android.", "com.android.", "java.", "kotlin.", "moe.shizuku", "rikka.")

    /** Замена имён пакетов на короткие хэши. */
    fun redact(text: String): String = pkgRe.replace(text) { m ->
        val s = m.value
        if (keep.any { s.startsWith(it) }) s else {
            val h = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            "pkg-" + h.take(4).joinToString("") { "%02x".format(it) }
        }
    }

    fun build(ctx: Context, hidePkgs: Boolean): String {
        val st = Settings.get(ctx)
        val sb = StringBuilder()
        sb.append("VertiPlay ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${if (BuildConfig.DEBUG) "debug" else "release"}\n")
        sb.append("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}\n")
        val m = DisplayUtil.metrics(ctx)
        sb.append("Display ${m.widthPixels}x${m.heightPixels} @${m.densityDpi}dpi, rot=${DisplayUtil.rotation(ctx)}, ${DisplayUtil.refreshRate(ctx)} Hz\n")
        sb.append("Shizuku: state=${ShizukuManager.state}, ver=${ShizukuManager.shizukuVersion}, uid=${ShizukuManager.shizukuUid}\n")
        sb.append("Gamepad: ${ShizukuManager.gamepadConnected} '${ShizukuManager.gamepadName}' compat=${ShizukuManager.gamepadCompat}\n")
        sb.append("Foreground: ${ShizukuManager.fgPkg}/${ShizukuManager.fgAct} method=${ShizukuManager.fgMethod}\n")
        sb.append("Settings: safe=${st.safeMode} paused=${st.paused} resizeActive=${st.resizeActive}\n")
        ShizukuManager.stats?.let {
            sb.append("Latency µs: p50=${it.p50} p95=${it.p95} p99=${it.p99} max=${it.max} dropped=${it.dropped} injErr=${it.injErr}\n")
        }
        val svc = ShizukuManager.service
        if (svc != null) {
            try { sb.append("Service: ${svc.diagnostics}\n") } catch (_: Throwable) { }
        }
        sb.append("\n--- LOG (last 500) ---\n")
        for (l in Logger.lines(500)) sb.append(l).append('\n')
        val out = sb.toString()
        return if (hidePkgs) redact(out) else out
    }

    /** Сохраняет отчёт локально, в приватный каталог. */
    fun saveLocal(ctx: Context, hidePkgs: Boolean): File {
        val dir = File(ctx.filesDir, "reports").also { it.mkdirs() }
        val name = "report-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        val f = File(dir, name)
        f.writeText(build(ctx, hidePkgs))
        return f
    }
}
