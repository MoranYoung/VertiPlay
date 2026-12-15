package dev.vertiplay.mapper

import dev.vertiplay.data.BindType
import dev.vertiplay.data.Binding
import dev.vertiplay.data.Layout

/**
 * Создание привязки по тому, что пользователь нажал на геймпаде
 * (схема «нажал кнопку → она появилась на экране → перетащил куда нужно»).
 */
object BindingFactory {

    /** Номер оси для источника «ось+»/«ось−», иначе -1. */
    fun axisOf(src: Int): Int = when {
        src in Codes.AXIS_POS until Codes.AXIS_POS + Codes.MAX_ABS -> src - Codes.AXIS_POS
        src in Codes.AXIS_NEG until Codes.AXIS_NEG + Codes.MAX_ABS -> src - Codes.AXIS_NEG
        else -> -1
    }

    /** Использует ли привязка именно этот физический источник (кнопку / ось / направление хата). */
    fun uses(b: Binding, res: Capture.Result): Boolean {
        val s = res.button
        return when (b.type) {
            BindType.STICK, BindType.CAMERA -> {
                val a = axisOf(s)
                a >= 0 && b.src != 0 && (a == axisOf(b.src) || a == axisOf(b.src2))
            }
            BindType.DPAD -> s != 0 && (b.src == s || b.src2 == s || b.src3 == s || b.src4 == s)
            else -> s != 0 && b.src == s
        }
    }

    /** Все привязки раскладки, которые отвечают этому нажатию. */
    fun find(layout: Layout, res: Capture.Result): List<Binding> = layout.items.filter { uses(it, res) }

    /** Новая привязка нужного типа, уже со своим источником и стартовой позицией (центр, со смещением). */
    fun create(res: Capture.Result, id: Int, index: Int): Binding {
        val s = res.button
        val axis = axisOf(s)
        val b: Binding
        when {
            s in Codes.HAT_UP..Codes.HAT_RIGHT -> {
                b = Binding(id, BindType.DPAD)
                b.src = Codes.HAT_UP; b.src2 = Codes.HAT_DOWN; b.src3 = Codes.HAT_LEFT; b.src4 = Codes.HAT_RIGHT
                b.label = "D"
            }
            axis in intArrayOf(Codes.ABS_X, Codes.ABS_Y) -> {
                b = Binding(id, BindType.STICK)
                b.src = res.stickX; b.src2 = res.stickY
                b.r = 0.14f; b.label = "L"
            }
            axis in intArrayOf(Codes.ABS_RX, Codes.ABS_RY) -> {
                b = Binding(id, BindType.CAMERA)
                b.src = res.stickX; b.src2 = res.stickY
                b.r = 0.2f; b.dead = 0.1f; b.label = "R"
            }
            axis >= 0 -> {          // триггеры и прочие оси
                b = Binding(id, BindType.TRIGGER)
                b.src = s
                b.label = Codes.axisName(axis).take(4)
            }
            else -> {
                b = Binding(id, BindType.HOLD)
                b.src = s
                b.label = Codes.label(s).take(4)
            }
        }
        // стартовое место: около центра, каждая следующая кнопка чуть смещена, чтобы не лежали стопкой
        val col = index % 5
        val row = (index / 5) % 4
        b.x = (0.5f + (col - 2) * 0.09f).coerceIn(0.05f, 0.95f)
        b.y = (0.45f + row * 0.09f).coerceIn(0.05f, 0.95f)
        if (b.type == BindType.DPAD) {
            // DPAD: сдвигаем всю крестовину к центру, чтобы все 4 точки были видны
            val dx = 0.5f - 0.15f; val dy = 0.45f - 0.65f
            for (i in 0..3) { b.dpad[i * 2] += dx; b.dpad[i * 2 + 1] += dy }
        }
        return b
    }
}
