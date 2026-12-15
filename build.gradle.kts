// Корневой файл сборки: плагины только объявляются, применяются в модуле.
// Плагин org.jetbrains.kotlin.android НЕ нужен — в AGP 9 Kotlin встроен.
plugins {
    alias(libs.plugins.android.application) apply false
}
