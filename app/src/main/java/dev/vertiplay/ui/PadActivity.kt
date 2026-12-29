package dev.vertiplay.ui

import android.view.KeyEvent
import android.view.MotionEvent
import androidx.appcompat.app.AppCompatActivity
import dev.vertiplay.data.Settings

/**
 * Базовая Activity с управлением геймпадом: B = «Назад». Крестовина/стрелки двигают фокус, A нажимает —
 * это стандартное поведение Android; здесь добавлены только кнопки, которых система не делает сама.
 *
 * Если управление геймпадом выключено в настройках (или перехвачено тестом геймпада, см. [padCaptured]),
 * события геймпада не доходят до интерфейса.
 */
open class PadActivity : AppCompatActivity() {

    /** Кнопки геймпада, которые обрабатывает эта Activity. */
    protected open fun padKeys(): Set<Int> = setOf(KeyEvent.KEYCODE_BUTTON_B)

    /** true — геймпад сейчас не управляет интерфейсом (идёт тест геймпада). */
    protected open fun padCaptured(): Boolean = false

    protected open fun onPadKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_B -> { onBackPressedDispatcher.onBackPressed(); true }
        else -> false
    }

    /** Первая кнопка геймпада, о которой Android не сообщил заранее (нет источника GAMEPAD): пора показать подсказки. */
    protected open fun onPadSeen() {}

    /** Все события геймпада до их обработки (для диагностики). */
    protected open fun onPadKeyEvent(ev: KeyEvent) {}
    protected open fun onPadMotionEvent(ev: MotionEvent) {}

    private fun padBlocked(): Boolean = !Settings.get(this).padControl || padCaptured()

    override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
        if (!PadInfo.isPadEvent(ev)) return super.dispatchKeyEvent(ev)
        if (ev.action == KeyEvent.ACTION_DOWN && PadInfo.noteKeyEvent()) onPadSeen()
        onPadKeyEvent(ev)
        if (padBlocked()) return true
        if (ev.keyCode in padKeys()) {
            if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) onPadKey(ev.keyCode)
            return true
        }
        return super.dispatchKeyEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (!PadInfo.isPadSource(ev.source)) return super.dispatchGenericMotionEvent(ev)
        onPadMotionEvent(ev)
        // поглощаем, чтобы система не превращала стики/крестовину в перемещение фокуса
        if (padBlocked()) return true
        return super.dispatchGenericMotionEvent(ev)
    }
}
