package dev.vertiplay.ui

import androidx.annotation.StringRes

/** Экран-вкладка, у которого есть «главное действие» на кнопке START геймпада. */
interface PadScreen {
    /** Подпись действия для подсказки (0 — действия нет). */
    @StringRes fun padPrimaryLabel(): Int
    fun onPadPrimary(): Boolean
    /** Геймпад подключён/отключён: фрагмент может показать свои подсказки. */
    fun onPadConnection(connected: Boolean) {}
}
