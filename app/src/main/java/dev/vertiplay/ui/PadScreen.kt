package dev.vertiplay.ui

/** Экран-вкладка, у которого есть «главное действие» на кнопке START геймпада. */
interface PadScreen {
    fun onPadPrimary(): Boolean
    /** Показать/скрыть подсказки кнопок геймпада рядом с элементами экрана. */
    fun onPadHints(show: Boolean)
}
