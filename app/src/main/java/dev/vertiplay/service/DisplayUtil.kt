package dev.vertiplay.service

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display

/** Параметры основного дисплея (логические, с учётом wm size и поворота). */
object DisplayUtil {
    fun display(ctx: Context): Display =
        ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

    fun rotation(ctx: Context): Int = try { display(ctx).rotation } catch (_: Throwable) { 0 }

    @Suppress("DEPRECATION")
    fun metrics(ctx: Context): DisplayMetrics {
        val m = DisplayMetrics()
        try { display(ctx).getRealMetrics(m) } catch (_: Throwable) { }
        if (m.widthPixels == 0) { m.widthPixels = 1080; m.heightPixels = 2400; m.density = 2.75f; m.densityDpi = 440 }
        return m
    }

    fun size(ctx: Context): IntArray {
        val m = metrics(ctx)
        return intArrayOf(m.widthPixels, m.heightPixels)
    }

    fun refreshRate(ctx: Context): Float = try { display(ctx).refreshRate } catch (_: Throwable) { 60f }

    fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()
}
