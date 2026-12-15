package dev.vertiplay.shizuku

import android.graphics.Rect
import android.os.Build
import android.os.IBinder
import android.util.Log

/**
 * Прижимает уменьшенный кадр к ВЕРХУ физического экрана.
 *
 * Почему это нужно: `wm overscan` удалён в Android 11. Остаётся только `wm size WxH`,
 * а при нём LogicalDisplay (system_server) центрирует картинку по вертикали — чёрные полосы
 * получаются и сверху, и снизу, хотя нужна только нижняя.
 *
 * Решение: после `wm size` мы сами переписываем проекцию физического дисплея в SurfaceFlinger
 * (SurfaceControl.Transaction.setDisplayProjection): displayRect = (0, 0, W, H') вместо
 * (0, (physH − H')/2, …). Всё через рефлексию, поэтому на «чужих» версиях Android это
 * просто вернёт ошибку и останется штатное центрирование.
 *
 * Ограничения:
 *  • DisplayManagerService перерисует проекцию при повороте/смене размера — вызывающий код
 *    обязан повторять [setProjection] (см. UserService.scheduleShift).
 *  • Системный InputReader по-прежнему считает кадр отцентрированным, поэтому НАСТОЯЩИЕ касания
 *    пальцем смещены на (physH − H')/2 px. Инжектируемые приложением касания (геймпад → экран)
 *    работают в логических координатах и не затронуты.
 */
object DisplayShifter {
    private const val TAG = "VertiPlayShift"

    @Volatile var lastError = ""
        private set

    @Volatile private var token: IBinder? = null

    private val sc: Class<*> by lazy { Class.forName("android.view.SurfaceControl") }

    /** Задать проекцию: логический кадр w×h выводится в прямоугольник (0, top, w, top+h). */
    fun setProjection(w: Int, h: Int, top: Int): String? {
        if (w <= 0 || h <= 0) return "bad size ${w}x$h"
        val tok = displayToken() ?: return fail("токен физического дисплея недоступен")
        val layerStack = Rect(0, 0, w, h)
        val displayRect = Rect(0, top, w, top + h)

        var firstErr = ""
        // 1) Android 11+ : SurfaceControl.Transaction#setDisplayProjection
        try {
            val txCls = Class.forName("android.view.SurfaceControl\$Transaction")
            val tx = txCls.getConstructor().newInstance()
            try {
                txCls.getMethod(
                    "setDisplayProjection",
                    IBinder::class.java, Int::class.javaPrimitiveType, Rect::class.java, Rect::class.java
                ).invoke(tx, tok, 0, layerStack, displayRect)
                txCls.getMethod("apply").invoke(tx)
            } finally {
                try { txCls.getMethod("close").invoke(tx) } catch (_: Throwable) { }
            }
            lastError = ""
            return null
        } catch (e: Throwable) {
            firstErr = describe(e)
        }

        // 2) Android ≤ 10 : статические openTransaction/setDisplayProjection/closeTransaction
        try {
            sc.getMethod("openTransaction").invoke(null)
            try {
                sc.getMethod(
                    "setDisplayProjection",
                    IBinder::class.java, Int::class.javaPrimitiveType, Rect::class.java, Rect::class.java
                ).invoke(null, tok, 0, layerStack, displayRect)
            } finally {
                sc.getMethod("closeTransaction").invoke(null)
            }
            lastError = ""
            return null
        } catch (e: Throwable) {
            return fail("setDisplayProjection: $firstErr / ${describe(e)}")
        }
    }

    // ---------------- токен физического дисплея ----------------

    private fun displayToken(): IBinder? {
        token?.let { return it }
        var t: IBinder? = null

        // Android 14+: методы переехали в com.android.server.display.DisplayControl (services.jar)
        if (Build.VERSION.SDK_INT >= 34) t = tokenViaDisplayControl()

        // Android 10–13: SurfaceControl.getPhysicalDisplayIds()/getPhysicalDisplayToken(long)
        if (t == null) {
            try {
                val ids = sc.getMethod("getPhysicalDisplayIds").invoke(null) as? LongArray
                if (ids != null && ids.isNotEmpty()) {
                    t = sc.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType).invoke(null, ids[0]) as? IBinder
                }
            } catch (e: Throwable) {
                Log.d(TAG, "getPhysicalDisplayToken: ${describe(e)}")
            }
        }
        // Запасной вариант
        if (t == null) {
            try {
                t = sc.getMethod("getInternalDisplayToken").invoke(null) as? IBinder
            } catch (e: Throwable) {
                Log.d(TAG, "getInternalDisplayToken: ${describe(e)}")
            }
        }
        token = t
        return t
    }

    private fun tokenViaDisplayControl(): IBinder? = try {
        val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
        val create = factory.getDeclaredMethod(
            "createClassLoader",
            String::class.java, String::class.java, String::class.java, ClassLoader::class.java,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, String::class.java
        )
        val cp = android.system.Os.getenv("SYSTEMSERVERCLASSPATH")
        val loader = create.invoke(null, cp, null, null, ClassLoader.getSystemClassLoader(), 0, true, null) as ClassLoader
        val dc = loader.loadClass("com.android.server.display.DisplayControl")
        val load = Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java)
        load.isAccessible = true
        load.invoke(Runtime.getRuntime(), dc, "android_servers")
        val ids = dc.getMethod("getPhysicalDisplayIds").invoke(null) as? LongArray
        if (ids != null && ids.isNotEmpty()) {
            dc.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType).invoke(null, ids[0]) as? IBinder
        } else null
    } catch (e: Throwable) {
        Log.d(TAG, "DisplayControl: ${describe(e)}")
        null
    }

    private fun describe(e: Throwable): String {
        val c = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
        return "${c.javaClass.simpleName}: ${c.message}"
    }

    private fun fail(msg: String): String {
        lastError = msg
        Log.w(TAG, msg)
        Hidden.note("SurfaceControl.setDisplayProjection")
        return msg
    }
}
