package dev.vertiplay.ui

import android.view.KeyEvent
import androidx.appcompat.app.AppCompatActivity

/**
 * Базовая Activity с управлением геймпадом: B = «Назад». Крестовина/стрелки двигают фокус, A нажимает —
 * это стандартное поведение Android; здесь добавлены только кнопки, которых система не делает сама.
 */
open class PadActivity : AppCompatActivity() {

    /** Кнопки геймпада, которые обрабатывает эта Activity. */
    protected open fun padKeys(): Set<Int> = setOf(KeyEvent.KEYCODE_BUTTON_B)

    /** true — после обработки событие всё равно уходит дальше (нужно диагностике геймпада). */
    protected open fun padPassThrough(): Boolean = false

    protected open fun onPadKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_B -> { onBackPressedDispatcher.onBackPressed(); true }
        else -> false
    }

    /** Первая кнопка геймпада, о которой Android не сообщил заранее (нет источника GAMEPAD): пора показать подсказки. */
    protected open fun onPadSeen() {}

    override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
        if (ev.action == KeyEvent.ACTION_DOWN && PadInfo.isPadEvent(ev) && PadInfo.noteKeyEvent()) onPadSeen()
        if (ev.keyCode in padKeys() && PadInfo.isPadEvent(ev)) {
            if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) onPadKey(ev.keyCode)
            return if (padPassThrough()) super.dispatchKeyEvent(ev) else true
        }
        return super.dispatchKeyEvent(ev)
    }
}
