package dev.vertiplay.data

import dev.vertiplay.R
import dev.vertiplay.mapper.Codes

/** Шаблоны пресетов (раздел 5). Раскладки рассчитаны на область экрана ПОСЛЕ обрезки снизу. */
enum class Template(val key: String, val titleRes: Int) {
    TACO("taco", R.string.tpl_taco),
    SHOOTER("shooter", R.string.tpl_shooter),
    MOBA("moba", R.string.tpl_moba),
    RACING("racing", R.string.tpl_racing),
    RUNNER("runner", R.string.tpl_runner),
    EMPTY("empty", R.string.tpl_empty)
}

object Templates {
    /**
     * Обрезка по умолчанию для новых пресетов: 37 % физической высоты экрана (под GameSir Taco).
     * Точнее — ползунком в пресете или мастером «Настройка вертикали».
     */
    const val DEFAULT_CUT_FRACTION = 0.37f

    fun create(t: Template, pkg: String, name: String, physH: Int): Preset {
        val p = Preset(Preset.newId(), pkg, name)
        p.template = t.key
        p.cutPx = if (t == Template.EMPTY) 0 else (physH * DEFAULT_CUT_FRACTION).toInt()
        p.screenEnabled = p.cutPx > 0
        p.mapperEnabled = true
        when (t) {
            Template.TACO, Template.SHOOTER -> { shooter(p.portrait); landscapeDefault(p.landscape) }
            Template.MOBA -> { moba(p.portrait); landscapeDefault(p.landscape) }
            Template.RACING -> { racing(p.portrait); landscapeDefault(p.landscape) }
            Template.RUNNER -> { runner(p.portrait) }
            Template.EMPTY -> {}
        }
        return p
    }

    private fun Layout.add(type: BindType, label: String, src: Int, x: Float, y: Float, r: Float = 0.065f, cfg: Binding.() -> Unit = {}): Binding {
        val b = Binding(nextId(), type)
        b.label = label; b.src = src; b.x = x; b.y = y; b.r = r
        b.cfg()
        items.add(b)
        return b
    }

    private fun Layout.sticks(lx: Float, ly: Float, lr: Float, cx: Float, cy: Float, cr: Float) {
        add(BindType.STICK, "L", Codes.AXIS_POS + Codes.ABS_X, lx, ly, lr) { src2 = Codes.AXIS_POS + Codes.ABS_Y; hold = false }
        add(BindType.CAMERA, "R", Codes.AXIS_POS + Codes.ABS_RX, cx, cy, cr) { src2 = Codes.AXIS_POS + Codes.ABS_RY; dead = 0.1f; accel = 0.3f }
    }

    private fun Layout.hat(cx: Float, cy: Float) {
        add(BindType.DPAD, "D", Codes.HAT_UP, cx, cy, 0.05f) {
            src2 = Codes.HAT_DOWN; src3 = Codes.HAT_LEFT; src4 = Codes.HAT_RIGHT
            dpad = floatArrayOf(cx, cy - 0.06f, cx, cy + 0.06f, cx - 0.12f, cy, cx + 0.12f, cy)
        }
    }

    private fun Layout.system() {
        add(BindType.HOLD, "Start", Codes.BTN_START, 0.93f, 0.06f, 0.04f)
        add(BindType.SPECIAL, "◎", Codes.BTN_SELECT, 0.5f, 0.5f, 0.03f) { special = Special.SHOW_ZONES; vis = Vis.HIDDEN }
        add(BindType.SPECIAL, "⏸", Codes.BTN_MODE, 0.5f, 0.5f, 0.03f) { special = Special.PAUSE; vis = Vis.HIDDEN }
    }

    /** Шутер: левый стик — движение, правый — камера с перезахватом, RT/A — огонь. */
    private fun shooter(l: Layout) {
        l.sticks(0.2f, 0.72f, 0.14f, 0.7f, 0.45f, 0.2f)
        l.add(BindType.TRIGGER, "RT", Codes.AXIS_POS + Codes.ABS_RZ, 0.86f, 0.66f, 0.075f)
        l.add(BindType.HOLD, "A", Codes.BTN_SOUTH, 0.88f, 0.80f)
        l.add(BindType.HOLD, "B", Codes.BTN_EAST, 0.76f, 0.88f)
        l.add(BindType.TAP, "X", Codes.BTN_NORTH, 0.64f, 0.80f)
        l.add(BindType.HOLD, "Y", Codes.BTN_WEST, 0.93f, 0.56f)
        l.add(BindType.TRIGGER, "LT", Codes.AXIS_POS + Codes.ABS_Z, 0.10f, 0.52f, 0.065f)
        l.add(BindType.HOLD, "LB", Codes.BTN_TL, 0.38f, 0.62f)
        l.add(BindType.HOLD, "RB", Codes.BTN_TR, 0.93f, 0.40f)
        l.add(BindType.TOGGLE, "L3", Codes.BTN_THUMBL, 0.05f, 0.88f, 0.05f)
        l.hat(0.12f, 0.36f)
        l.system()
    }

    private fun moba(l: Layout) {
        l.add(BindType.STICK, "L", Codes.AXIS_POS + Codes.ABS_X, 0.18f, 0.72f, 0.14f) { src2 = Codes.AXIS_POS + Codes.ABS_Y }
        l.add(BindType.STICK, "R", Codes.AXIS_POS + Codes.ABS_RX, 0.78f, 0.50f, 0.12f) { src2 = Codes.AXIS_POS + Codes.ABS_RY; hold = false }
        l.add(BindType.HOLD, "A", Codes.BTN_SOUTH, 0.86f, 0.80f, 0.08f)
        l.add(BindType.HOLD, "B", Codes.BTN_EAST, 0.74f, 0.88f)
        l.add(BindType.HOLD, "X", Codes.BTN_NORTH, 0.64f, 0.78f)
        l.add(BindType.HOLD, "Y", Codes.BTN_WEST, 0.93f, 0.66f)
        l.add(BindType.TAP, "RB", Codes.BTN_TR, 0.93f, 0.36f)
        l.add(BindType.TAP, "LB", Codes.BTN_TL, 0.50f, 0.90f)
        l.add(BindType.TAP, "RT", Codes.AXIS_POS + Codes.ABS_RZ, 0.60f, 0.62f)
        l.add(BindType.TAP, "LT", Codes.AXIS_POS + Codes.ABS_Z, 0.40f, 0.78f)
        l.hat(0.12f, 0.40f)
        l.system()
    }

    /** Гонки: руль — стик (ось X как кнопки лево/право), газ/тормоз — триггеры. */
    private fun racing(l: Layout) {
        l.add(BindType.HOLD, "◀", Codes.AXIS_NEG + Codes.ABS_X, 0.12f, 0.80f, 0.09f)
        l.add(BindType.HOLD, "▶", Codes.AXIS_POS + Codes.ABS_X, 0.34f, 0.80f, 0.09f)
        l.add(BindType.TRIGGER, "GAS", Codes.AXIS_POS + Codes.ABS_RZ, 0.88f, 0.80f, 0.10f)
        l.add(BindType.TRIGGER, "BRAKE", Codes.AXIS_POS + Codes.ABS_Z, 0.68f, 0.84f, 0.08f)
        l.add(BindType.HOLD, "A", Codes.BTN_SOUTH, 0.88f, 0.62f)
        l.add(BindType.HOLD, "B", Codes.BTN_EAST, 0.70f, 0.66f)
        l.add(BindType.TAP, "X", Codes.BTN_NORTH, 0.50f, 0.90f)
        l.add(BindType.TAP, "Y", Codes.BTN_WEST, 0.50f, 0.20f)
        l.system()
    }

    /** Раннер: кнопки — прыжок/слайд, D-pad — свайпы. */
    private fun runner(l: Layout) {
        l.add(BindType.HOLD, "A", Codes.BTN_SOUTH, 0.5f, 0.62f, 0.08f)
        l.add(BindType.HOLD, "B", Codes.BTN_EAST, 0.5f, 0.82f, 0.08f)
        val sw = { src: Int, x2: Float, y2: Float, lab: String ->
            l.add(BindType.SWIPE, lab, src, 0.5f, 0.5f, 0.05f) { this.x2 = x2; this.y2 = y2; durMs = 90 }
        }
        sw(Codes.HAT_LEFT, 0.2f, 0.5f, "←")
        sw(Codes.HAT_RIGHT, 0.8f, 0.5f, "→")
        sw(Codes.HAT_UP, 0.5f, 0.2f, "↑")
        sw(Codes.HAT_DOWN, 0.5f, 0.8f, "↓")
        l.system()
    }

    /** Универсальная раскладка для ландшафта (отдельная от портретной). */
    private fun landscapeDefault(l: Layout) {
        l.sticks(0.14f, 0.66f, 0.12f, 0.78f, 0.45f, 0.18f)
        l.add(BindType.HOLD, "A", Codes.BTN_SOUTH, 0.90f, 0.74f, 0.07f)
        l.add(BindType.HOLD, "B", Codes.BTN_EAST, 0.82f, 0.86f, 0.07f)
        l.add(BindType.HOLD, "X", Codes.BTN_NORTH, 0.74f, 0.74f, 0.07f)
        l.add(BindType.HOLD, "Y", Codes.BTN_WEST, 0.82f, 0.62f, 0.07f)
        l.add(BindType.TRIGGER, "RT", Codes.AXIS_POS + Codes.ABS_RZ, 0.92f, 0.50f, 0.07f)
        l.add(BindType.TRIGGER, "LT", Codes.AXIS_POS + Codes.ABS_Z, 0.08f, 0.40f, 0.07f)
        l.add(BindType.HOLD, "LB", Codes.BTN_TL, 0.28f, 0.84f, 0.06f)
        l.add(BindType.HOLD, "RB", Codes.BTN_TR, 0.92f, 0.32f, 0.06f)
        l.hat(0.12f, 0.20f)
        l.system()
    }
}
