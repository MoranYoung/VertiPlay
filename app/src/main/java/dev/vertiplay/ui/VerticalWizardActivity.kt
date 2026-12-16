package dev.vertiplay.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import dev.vertiplay.R
import dev.vertiplay.data.JsonStore
import dev.vertiplay.databinding.ActivityVerticalWizardBinding
import dev.vertiplay.service.DisplayUtil
import dev.vertiplay.service.ProfileSync
import dev.vertiplay.shizuku.ShizukuManager
import org.json.JSONObject
import kotlin.math.hypot

/**
 * Мастер «Настройка вертикали»: контур телефона, пользователь двигает линию «верх контроллера» —
 * считаются px, % и мм (по физическому DPI) и предлагается пресет.
 */
class VerticalWizardActivity : AppCompatActivity() {
    private lateinit var b: ActivityVerticalWizardBinding
    private var physW = 1080
    private var physH = 2400
    private var presetId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityVerticalWizardBinding.inflate(layoutInflater)
        setContentView(b.root)
        presetId = intent.getStringExtra(PresetEditorActivity.EXTRA_ID)
        val sz = DisplayUtil.size(this)
        physW = minOf(sz[0], sz[1]); physH = maxOf(sz[0], sz[1])
        ShizukuManager.async { s ->
            try {
                val o = JSONObject(s.displayInfo)
                if (o.optInt("physH") > 0) { physW = o.optInt("physW"); physH = o.optInt("physH") }
            } catch (_: Throwable) { }
        }
        val store = JsonStore.get(this)
        val preset = presetId?.let { store.preset(it) }
        b.phone.aspect = physW.toFloat() / physH
        b.phone.fraction = (preset?.cutPx ?: (physH * dev.vertiplay.data.Templates.DEFAULT_CUT_FRACTION).toInt()).toFloat() / physH
        b.phone.onChange = { update() }
        b.btnFromMm.setOnClickListener {
            val mm = b.etMm.text.toString().replace(',', '.').toFloatOrNull() ?: return@setOnClickListener
            val ydpi = DisplayUtil.metrics(this).ydpi
            b.phone.fraction = (mm / 25.4f * ydpi / physH).coerceIn(0f, 0.5f)
            update()
        }
        b.btnSave.setText(if (preset != null) R.string.vw_save else R.string.close)
        b.btnSave.setOnClickListener {
            if (preset != null) {
                preset.cutPx = (b.phone.fraction * physH).toInt()
                preset.screenEnabled = preset.cutPx > 0 || preset.screenEnabled
                store.save(preset)
                ProfileSync.pushAll(this)
                Ui.toast(this, R.string.saved)
            }
            finish()
        }
        update()
    }

    private fun update() {
        val m = DisplayUtil.metrics(this)
        val cut = (b.phone.fraction * physH).toInt()
        val mm = cut / m.ydpi * 25.4f
        val diag = hypot(m.widthPixels / m.xdpi, m.heightPixels / m.ydpi)
        b.tvResult.text = getString(R.string.vw_result, cut, b.phone.fraction * 100f, mm, physH - cut, diag)
    }
}

/** Контур телефона с перетаскиваемой линией «верх контроллера» (снизу вверх). */
class PhoneOutlineView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var aspect = 0.45f
    var fraction = dev.vertiplay.data.Templates.DEFAULT_CUT_FRACTION
        set(v) { field = v.coerceIn(0f, 0.5f); invalidate() }
    var onChange: (() -> Unit)? = null

    private val dens = ctx.resources.displayMetrics.density
    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF4FC3F7.toInt(); strokeWidth = 3f * dens }
    private val dead = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0x88EF5350.toInt() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFFFB74D.toInt(); strokeWidth = 4f * dens }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 14f * dens; textAlign = Paint.Align.CENTER }
    private val r = RectF()

    private fun rect(): RectF {
        val pad = 12f * dens
        var h = height - 2 * pad
        var w = h * aspect
        if (w > width - 2 * pad) { w = width - 2 * pad; h = w / aspect }
        val l = (width - w) / 2
        val t = (height - h) / 2
        r.set(l, t, l + w, t + h)
        return r
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val rc = rect()
        if (e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_MOVE) {
            parent?.requestDisallowInterceptTouchEvent(true)
            fraction = ((rc.bottom - e.y) / rc.height()).coerceIn(0f, 0.5f)
            onChange?.invoke()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDraw(c: Canvas) {
        val rc = rect()
        val y = rc.bottom - rc.height() * fraction
        c.drawRect(rc.left, y, rc.right, rc.bottom, dead)
        c.drawRoundRect(rc, 24f * dens, 24f * dens, body)
        c.drawLine(rc.left - 6f * dens, y, rc.right + 6f * dens, y, line)
        c.drawText(context.getString(R.string.vw_controller), rc.centerX(), (y + rc.bottom) / 2, txt)
        c.drawText(context.getString(R.string.vw_game_area), rc.centerX(), (rc.top + y) / 2, txt)
    }
}
