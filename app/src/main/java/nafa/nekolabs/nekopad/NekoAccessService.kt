package nafa.nekolabs.nekopad

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.math.hypot
import kotlin.math.min

/**
 * Mode tanpa root: report dari HP controller diubah menjadi sentuhan di titik layar
 * yang diatur pengguna (dispatchGesture, goresan yang disambung terus-menerus).
 */
class NekoAccessService : AccessibilityService() {

    private class Act(var d: GestureDescription.StrokeDescription, var x: Float, var y: Float)

    private val lock = Any()
    private val desired = LinkedHashMap<String, PointF>()
    private val active = HashMap<String, Act>()
    private var busy = false
    private val h = Handler(Looper.getMainLooper())
    private val profiles = HashMap<Int, Map<String, Marker>>()
    private var editor: View? = null

    override fun onServiceConnected() {
        inst = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        inst = null
        h.post { removeEditor() }
        return super.onUnbind(intent)
    }

    private fun screen(): DisplayMetrics {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        return dm
    }

    fun reloadProfile(slot: Int) {
        profiles.remove(slot)
    }

    private fun profile(slot: Int): Map<String, Marker> =
        profiles.getOrPut(slot) { Profiles.load(this, slot) }

    /** Dipanggil dari thread server setiap ada report baru. */
    fun onReport(slot: Int, f: ByteArray) {
        val dm = screen()
        val w = dm.widthPixels.toFloat()
        val hh = dm.heightPixels.toFloat()
        val prof = profile(slot)
        val out = LinkedHashMap<String, PointF>()
        fun pt(key: String): PointF? {
            val m = prof[key] ?: return null
            if (!m.on) return null
            return PointF(m.x * w, m.y * hh)
        }
        val mask = (f[0].toInt() and 0xFF) or ((f[1].toInt() and 0xFF) shl 8)
        for (b in 0..11) if (((mask shr b) and 1) == 1) pt("b$b")?.let { out["b$b"] = it }
        if ((f[7].toInt() and 0xFF) > 100) pt("b12")?.let { out["b12"] = it }
        if ((f[8].toInt() and 0xFF) > 100) pt("b13")?.let { out["b13"] = it }
        val hat = f[2].toInt() and 0x0F
        if (hat == 7 || hat == 0 || hat == 1) pt("du")?.let { out["du"] = it }
        if (hat in 1..3) pt("dr")?.let { out["dr"] = it }
        if (hat in 3..5) pt("dd")?.let { out["dd"] = it }
        if (hat in 5..7) pt("dl")?.let { out["dl"] = it }
        val minDim = min(w, hh)
        for ((k, ax, ay) in listOf(Triple("sl", 3, 4), Triple("sr", 5, 6))) {
            val m = prof[k] ?: continue
            if (!m.on) continue
            val x = f[ax].toInt().toFloat() / 127f
            val y = f[ay].toInt().toFloat() / 127f
            if (hypot(x, y) < .12f) continue
            val r = m.size * minDim
            out[k] = PointF(m.x * w + x * r, m.y * hh + y * r)
        }
        setSlot(slot, out)
    }

    fun clearSlot(slot: Int) = setSlot(slot, emptyMap())

    private fun setSlot(slot: Int, touches: Map<String, PointF>) {
        val prefix = "s$slot:"
        synchronized(lock) {
            desired.keys.removeAll { it.startsWith(prefix) }
            for ((k, v) in touches) desired[prefix + k] = v
        }
        h.post { pump() }
    }

    private fun path(x: Float, y: Float, x2: Float?, y2: Float?): Path {
        val p = Path()
        p.moveTo(x, y)
        if (x2 != null && y2 != null && (x2 != x || y2 != y)) p.lineTo(x2, y2)
        return p
    }

    private fun pump() {
        if (busy) return
        val snap: Map<String, PointF>
        synchronized(lock) { snap = LinkedHashMap(desired) }
        val b = GestureDescription.Builder()
        var n = 0
        val ended = ArrayList<String>()
        for ((k, a) in active) {
            if (!snap.containsKey(k)) {
                if (n < 10) {
                    b.addStroke(a.d.continueStroke(path(a.x, a.y, null, null), 0, 10, false))
                    n++
                }
                ended.add(k)
            }
        }
        for (k in ended) active.remove(k)
        for ((k, t) in snap) {
            if (n >= 10) break
            val a = active[k]
            if (a == null) {
                val sd = GestureDescription.StrokeDescription(path(t.x, t.y, t.x + 0.5f, t.y), 0, STEP, true)
                b.addStroke(sd)
                active[k] = Act(sd, t.x + 0.5f, t.y)
            } else {
                val sd = a.d.continueStroke(path(a.x, a.y, t.x, t.y), 0, STEP, true)
                b.addStroke(sd)
                a.d = sd
                a.x = t.x
                a.y = t.y
            }
            n++
        }
        if (n == 0) return
        busy = true
        val ok = try {
            dispatchGesture(b.build(), object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { busy = false; pump() }
                override fun onCancelled(g: GestureDescription?) { active.clear(); busy = false; pump() }
            }, h)
        } catch (_: Exception) {
            false
        }
        if (!ok) { busy = false; active.clear() }
    }

    // ---------- editor titik tombol ----------

    fun showEditor(slot: Int) {
        h.post {
            removeEditor()
            val dm = screen()
            val prof = Profiles.load(this, slot)
            val root = FrameLayout(this)
            val mv = MarkerView(this, prof, dm.widthPixels, dm.heightPixels)
            root.addView(mv, FrameLayout.LayoutParams(-1, -1))
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(0xCC000000.toInt())
            }
            fun btn(t: String, a: () -> Unit) = bar.addView(Button(this).apply {
                text = t
                isAllCaps = false
                setOnClickListener { a() }
            })
            btn("Aktif/Mati") { mv.toggleSelected() }
            btn("Kecil") { mv.resizeSelected(0.88f) }
            btn("Besar") { mv.resizeSelected(1.14f) }
            btn("Simpan") {
                Profiles.save(this, slot, prof)
                reloadProfile(slot)
                Toast.makeText(this, "Tersimpan (Pemain ${slot + 1})", Toast.LENGTH_SHORT).show()
            }
            btn("Tutup") { removeEditor() }
            root.addView(bar, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL))
            val lp = WindowManager.LayoutParams(
                -1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(root, lp)
            editor = root
        }
    }

    fun removeEditor() {
        editor?.let {
            try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it) } catch (_: Exception) {}
        }
        editor = null
    }

    private class MarkerView(ctx: Context, val prof: Map<String, Marker>, val sw: Int, val sh: Int) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var sel: String? = null
        private val dens = resources.displayMetrics.density
        private val labels = Profiles.KEYS.toMap()

        private fun radius(m: Marker) = m.size * min(sw, sh)

        fun toggleSelected() { sel?.let { prof[it]?.let { m -> m.on = !m.on } }; invalidate() }
        fun resizeSelected(f: Float) {
            sel?.let { prof[it]?.let { m -> m.size = (m.size * f).coerceIn(.02f, .25f) } }
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            paint.textAlign = Paint.Align.CENTER
            for ((k, m) in prof) {
                val cx = m.x * sw
                val cy = m.y * sh
                val r = radius(m)
                paint.style = Paint.Style.FILL
                paint.color = if (m.on) 0x553B73C9 else 0x33888888
                c.drawCircle(cx, cy, r, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = (if (k == sel) 4f else 2f) * dens
                paint.color = if (k == sel) 0xFFFFD54F.toInt() else if (m.on) 0xFFFFFFFF.toInt() else 0x88FFFFFF.toInt()
                c.drawCircle(cx, cy, r, paint)
                paint.style = Paint.Style.FILL
                paint.color = 0xFFFFFFFF.toInt()
                paint.textSize = min(r * .8f, 18 * dens)
                c.drawText(labels[k] ?: k, cx, cy + paint.textSize / 3f, paint)
            }
        }

        private var dx = 0f
        private var dy = 0f
        private var drag: String? = null

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    var best: String? = null
                    var bd = Float.MAX_VALUE
                    for ((k, m) in prof) {
                        val d = hypot(e.x - m.x * sw, e.y - m.y * sh)
                        if (d <= maxOf(radius(m), 30 * dens) && d < bd) { bd = d; best = k }
                    }
                    sel = best
                    drag = best
                    best?.let { dx = e.x - prof[it]!!.x * sw; dy = e.y - prof[it]!!.y * sh }
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> drag?.let {
                    val m = prof[it]!!
                    m.x = ((e.x - dx) / sw).coerceIn(0f, 1f)
                    m.y = ((e.y - dy) / sh).coerceIn(0f, 1f)
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> drag = null
            }
            return true
        }
    }

    companion object {
        @Volatile var inst: NekoAccessService? = null
        private const val STEP = 60L
    }
}
