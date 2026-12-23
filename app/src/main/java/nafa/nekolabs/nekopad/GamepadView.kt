package nafa.nekolabs.nekopad

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** Elemen layout bebas. type: 0 tombol, 1 d-pad, 2 stick (bind 0 kiri, 1 kanan). shape: 0 bulat, 1 pil. */
class El(
    var type: Int, var bind: Int, var label: String,
    var x: Float, var y: Float, var size: Float, var shape: Int, var color: Int
)

class GamepadView(ctx: Context) : View(ctx) {

    var skin: Skin = Skins.all[3]
        set(v) { field = v; buildLayout(); invalidate() }
    // ---- tema ----
    var themeOn = false
    var themeAll = false
    var themeBitmap: android.graphics.Bitmap? = null
    var themePreset = 0          // 0 = gambar / polos, 1.. = gradien bawaan
    var themeDim = 0.35f         // 0..0.9 gelapkan gambar
    var themeAlpha = 0.85f       // 0.3..1 transparansi tombol
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bgRect = android.graphics.RectF()
    private val srcR = android.graphics.Rect()
    fun themeActive() = themeOn && (skin.arrange == Arrange.CUSTOM || themeAll)
    fun setTheme() { invalidate() }
    var status: String = ""
        set(v) { field = v; postInvalidate() }
    var haptics = true
    var onMenu: (() -> Unit)? = null
    var onReport: ((ByteArray) -> Unit)? = null

    // ---- layout bebas ----
    val customEls = ArrayList<El>()
    var selected: El? = null
    var editMode = false
        set(v) {
            field = v
            selected = null
            releaseAll()
            buildLayout()
            invalidate()
        }
    private var dragging = false
    private var dragDx = 0f
    private var dragDy = 0f

    private class Ctl(val id: Int, val label: String, val r: RectF, val round: Boolean) {
        val hit = RectF()
        var color = 0
        var custom = false
    }

    private val ctls = ArrayList<Ctl>()
    private val dens = resources.displayMetrics.density
    private var hasDpad = true
    private val dpadC = PointF()
    private var dpadR = 0f
    private val stickC = arrayOf(PointF(), PointF())
    private val stickRs = floatArrayOf(0f, 0f)
    private val stickOn = booleanArrayOf(false, false)
    private val gearC = PointF()
    private var gearR = 0f
    private var faceR = 0f

    private val down = BooleanArray(16)
    private var hat = 8
    private val stickV = arrayOf(floatArrayOf(0f, 0f), floatArrayOf(0f, 0f))
    private val stickPtr = intArrayOf(-1, -1)
    private val ignored = HashSet<Int>()
    private var prevCombined = 0
    private var lastReport = ByteArray(0)
    private val st = PadState()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val rect = RectF()
    private val path = Path()

    init {
        loadJson(null)
    }

    fun currentReport(): ByteArray = st.toReport()

    // ---------- penyimpanan layout bebas ----------

    fun toJson(): String {
        val arr = JSONArray()
        for (e in customEls) {
            arr.put(JSONObject()
                .put("t", e.type).put("b", e.bind).put("l", e.label)
                .put("x", e.x.toDouble()).put("y", e.y.toDouble()).put("s", e.size.toDouble())
                .put("sh", e.shape).put("c", e.color))
        }
        return arr.toString()
    }

    fun loadJson(js: String?) {
        customEls.clear()
        var ok = false
        if (js != null) {
            try {
                val arr = JSONArray(js)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    customEls.add(El(o.getInt("t"), o.getInt("b"), o.getString("l"),
                        o.getDouble("x").toFloat(), o.getDouble("y").toFloat(), o.getDouble("s").toFloat(),
                        o.getInt("sh"), o.getInt("c")))
                }
                ok = true
            } catch (_: Exception) {
                customEls.clear()
            }
        }
        if (!ok) customEls.addAll(defaultCustom())
        selected = null
        buildLayout()
        invalidate()
    }

    fun resetCustom() {
        customEls.clear()
        customEls.addAll(defaultCustom())
        selected = null
        buildLayout()
        invalidate()
    }

    private fun defaultCustom(): List<El> = listOf(
        El(2, 0, "", .17f, .56f, .16f, 0, 0),
        El(1, 0, "", .36f, .82f, .15f, 0, 0),
        El(2, 1, "", .64f, .82f, .16f, 0, 0),
        El(0, Btn.S, "A", .83f, .71f, .085f, 0, 0xFF4CA84C.toInt()),
        El(0, Btn.E, "B", .898f, .56f, .085f, 0, 0xFFC94040.toInt()),
        El(0, Btn.W, "X", .762f, .56f, .085f, 0, 0xFF3B73C9.toInt()),
        El(0, Btn.N, "Y", .83f, .41f, .085f, 0, 0xFFD7B332.toInt()),
        El(0, Btn.L2, "L2", .11f, .075f, .05f, 1, 0),
        El(0, Btn.L1, "L1", .11f, .17f, .045f, 1, 0),
        El(0, Btn.R2, "R2", .89f, .075f, .05f, 1, 0),
        El(0, Btn.R1, "R1", .89f, .17f, .045f, 1, 0),
        El(0, Btn.SELECT, "SEL", .42f, .42f, .04f, 1, 0),
        El(0, Btn.START, "START", .58f, .42f, .04f, 1, 0),
        El(0, Btn.HOME, "HOME", .5f, .28f, .05f, 0, 0)
    )

    // ---------- API edit ----------

    private fun addEl(e: El) {
        customEls.add(e)
        selected = e
        buildLayout()
        invalidate()
    }

    fun addButton(bind: Int, label: String) {
        val pill = bind == Btn.L1 || bind == Btn.R1 || bind == Btn.L2 || bind == Btn.R2 ||
                bind == Btn.SELECT || bind == Btn.START
        addEl(El(0, bind, label, .5f, .5f, if (pill) .045f else .07f, if (pill) 1 else 0, 0))
    }

    fun addDpad(): Boolean {
        if (customEls.any { it.type == 1 }) return false
        addEl(El(1, 0, "", .5f, .5f, .15f, 0, 0))
        return true
    }

    fun addStick(k: Int): Boolean {
        if (customEls.any { it.type == 2 && it.bind == k }) return false
        addEl(El(2, k, "", .5f, .5f, .15f, 0, 0))
        return true
    }

    fun deleteSelected() {
        val s = selected ?: return
        customEls.remove(s)
        selected = null
        buildLayout()
        invalidate()
    }

    fun resizeSelected(f: Float) {
        val s = selected ?: return
        s.size = (s.size * f).coerceIn(.025f, .3f)
        buildLayout()
        invalidate()
    }

    fun cycleColor() {
        val s = selected ?: return
        if (s.type != 0) return
        val pal = intArrayOf(0, 0xFF4CA84C.toInt(), 0xFFC94040.toInt(), 0xFF3B73C9.toInt(),
            0xFFD7B332.toInt(), 0xFF8E4EC6.toInt(), 0xFFE8E8EC.toInt())
        val i = pal.indexOf(s.color)
        s.color = pal[(i + 1) % pal.size]
        buildLayout()
        invalidate()
    }

    fun toggleShape() {
        val s = selected ?: return
        if (s.type != 0) return
        s.shape = 1 - s.shape
        buildLayout()
        invalidate()
    }

    fun setSelectedLabel(t: String) {
        selected?.let { if (it.type == 0) { it.label = t; buildLayout(); invalidate() } }
    }

    fun setSelectedBind(b: Int) {
        selected?.let { if (it.type == 0) { it.bind = b; buildLayout(); invalidate() } }
    }

    private fun releaseAll() {
        java.util.Arrays.fill(down, false)
        hat = 8
        for (v in stickV) { v[0] = 0f; v[1] = 0f }
        stickPtr[0] = -1; stickPtr[1] = -1
        ignored.clear()
        st.buttons = 0; st.hat = 8
        st.lx = 0; st.ly = 0; st.rx = 0; st.ry = 0; st.lt = 0; st.rt = 0
        prevCombined = 0
        val r = st.toReport()
        if (!r.contentEquals(lastReport)) {
            lastReport = r
            onReport?.invoke(r)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        buildLayout()
    }

    private fun add(id: Int, label: String, cx: Float, cy: Float, hw: Float, hh: Float, round: Boolean): Ctl {
        val c = Ctl(id, label, RectF(cx - hw, cy - hh, cx + hw, cy + hh), round)
        c.hit.set(c.r)
        c.hit.inset(-8 * dens, -8 * dens)
        ctls.add(c)
        return c
    }

    private fun boundsOf(e: El, w: Float, h: Float, out: RectF) {
        val cx = e.x * w
        val cy = e.y * h
        val r = e.size * h
        if (e.type == 0 && e.shape == 1) out.set(cx - r * 2.4f, cy - r, cx + r * 2.4f, cy + r)
        else out.set(cx - r, cy - r, cx + r, cy + r)
    }

    private fun buildLayout() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        ctls.clear()
        val s = skin
        gearC.set(.5f * w, .07f * h)
        gearR = .045f * h

        if (s.arrange == Arrange.CUSTOM) {
            hasDpad = false
            stickOn[0] = false; stickOn[1] = false
            for (e in customEls) {
                when (e.type) {
                    0 -> {
                        boundsOf(e, w, h, rect)
                        val c = add(e.bind, e.label, rect.centerX(), rect.centerY(),
                            rect.width() / 2f, rect.height() / 2f, e.shape == 0)
                        c.color = e.color
                        c.custom = true
                    }
                    1 -> if (!hasDpad) {
                        hasDpad = true
                        dpadC.set(e.x * w, e.y * h)
                        dpadR = e.size * h
                    }
                    2 -> {
                        val k = e.bind.coerceIn(0, 1)
                        if (!stickOn[k]) {
                            stickOn[k] = true
                            stickC[k].set(e.x * w, e.y * h)
                            stickRs[k] = e.size * h
                        }
                    }
                }
            }
            return
        }

        hasDpad = true
        val sticks = s.arrange != Arrange.DIGITAL
        stickOn[0] = sticks; stickOn[1] = sticks

        s.l2?.let { add(Btn.L2, it, .11f * w, .075f * h, .08f * w, .05f * h, false) }
        s.r2?.let { add(Btn.R2, it, .89f * w, .075f * h, .08f * w, .05f * h, false) }
        val shY = if (s.l2 != null) .17f * h else .10f * h
        add(Btn.L1, s.l1, .11f * w, shY, .08f * w, .04f * h, false)
        add(Btn.R1, s.r1, .89f * w, shY, .08f * w, .04f * h, false)

        val ux = .17f * w
        val uy = .56f * h
        val lowY = .82f * h
        val sr = .16f * h
        stickRs[0] = sr; stickRs[1] = sr
        when (s.arrange) {
            Arrange.PS -> {
                dpadC.set(ux, uy); dpadR = .22f * h
                stickC[0].set(.36f * w, lowY); stickC[1].set(.64f * w, lowY)
            }
            Arrange.XBOX -> {
                stickC[0].set(ux, uy); stickC[1].set(.64f * w, lowY)
                dpadC.set(.36f * w, lowY); dpadR = .15f * h
            }
            else -> {
                dpadC.set(ux, uy); dpadR = .22f * h
            }
        }

        val fx = .83f * w
        val fy = .56f * h
        val d = .15f * h
        faceR = .085f * h
        add(Btn.S, s.face[0], fx, fy + d, faceR, faceR, true)
        add(Btn.E, s.face[1], fx + d, fy, faceR, faceR, true)
        add(Btn.W, s.face[2], fx - d, fy, faceR, faceR, true)
        add(Btn.N, s.face[3], fx, fy - d, faceR, faceR, true)

        if (sticks) {
            val off = sr * 1.55f
            add(Btn.L3, "L3", stickC[0].x, stickC[0].y - off, .04f * h, .04f * h, true)
            add(Btn.R3, "R3", stickC[1].x, stickC[1].y - off, .04f * h, .04f * h, true)
        }

        s.select?.let { add(Btn.SELECT, it, .42f * w, .42f * h, .035f * w, .035f * h, false) }
        s.start?.let { add(Btn.START, it, .58f * w, .42f * h, .035f * w, .035f * h, false) }
        s.home?.let { add(Btn.HOME, it, .5f * w, .28f * h, .05f * h, .05f * h, true) }
        s.share?.let { add(Btn.SHARE, it, .5f * w, .56f * h, .045f * h, .045f * h, true) }
    }

    // ---------- gambar ----------

    private fun mix(c: Int, t: Int, f: Float): Int {
        fun ch(sh: Int): Int {
            val a = (c shr sh) and 255
            val b = (t shr sh) and 255
            return (a + (b - a) * f).roundToInt()
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun pressedColor(c: Int) = mix(c, 0xFF8A8F99.toInt(), .45f)

    private fun inkFor(bg: Int, def: Int): Int {
        val lum = (((bg shr 16) and 255) * 299 + ((bg shr 8) and 255) * 587 + (bg and 255) * 114) / 1000
        return if (lum > 170) 0xFF22252B.toInt() else if (lum < 60) def else 0xFFFFFFFF.toInt()
    }

    private fun centeredText(c: Canvas, s: String, cx: Float, cy: Float, size: Float, color: Int) {
        text.textSize = size
        text.color = color
        val fm = text.fontMetrics
        c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, text)
    }

    private fun glyph(c: Canvas, g: String, cx: Float, cy: Float, size: Float, color: Int) {
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = size * .16f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        val r = size * .5f
        when (g) {
            Glyph.CROSS -> {
                c.drawLine(cx - r * .8f, cy - r * .8f, cx + r * .8f, cy + r * .8f, paint)
                c.drawLine(cx + r * .8f, cy - r * .8f, cx - r * .8f, cy + r * .8f, paint)
            }
            Glyph.CIRCLE -> c.drawCircle(cx, cy, r * .9f, paint)
            Glyph.SQUARE -> {
                rect.set(cx - r * .8f, cy - r * .8f, cx + r * .8f, cy + r * .8f)
                c.drawRect(rect, paint)
            }
            Glyph.TRI -> {
                path.reset()
                path.moveTo(cx, cy - r)
                path.lineTo(cx + r, cy + r * .8f)
                path.lineTo(cx - r, cy + r * .8f)
                path.close()
                c.drawPath(path, paint)
            }
            else -> centeredText(c, g, cx, cy, size * 1.1f, color)
        }
        paint.style = Paint.Style.FILL
    }

    override fun onDraw(c: Canvas) {
        val s = skin
        val h = height.toFloat()
        val themed = themeActive() && !editMode
        if (themed) drawThemeBg(c) else c.drawColor(s.body)

        val head = if (editMode) "MODE EDIT: seret untuk memindah, tap untuk memilih" else status
        val lines = head.split("\n")
        for (i in lines.indices) {
            centeredText(c, lines[i], width / 2f, .15f * h + i * .05f * h, .035f * h, if (themed) 0xCCFFFFFF.toInt() else mix(s.ink, s.body, .35f))
        }

        if (!editMode) {
            paint.style = Paint.Style.FILL
            paint.color = s.plate
            c.drawCircle(gearC.x, gearC.y, gearR, paint)
            paint.color = s.ink
            for (i in -1..1) {
                rect.set(gearC.x - gearR * .5f, gearC.y + i * gearR * .35f - gearR * .07f,
                    gearC.x + gearR * .5f, gearC.y + i * gearR * .35f + gearR * .07f)
                c.drawRect(rect, paint)
            }
        }

        val layer = if (themed) c.saveLayerAlpha(0f, 0f, width.toFloat(), h, (themeAlpha * 255).toInt()) else -1
        if (hasDpad) drawDpad(c, s)
        for (i in 0..1) if (stickOn[i]) drawStick(c, s, i)

        for (ctl in ctls) {
            val pr = down[ctl.id]
            val cx = ctl.r.centerX()
            val cy = ctl.r.centerY()
            if (!ctl.custom && ctl.id in 0..3) {
                val fill = s.faceFill[ctl.id]
                paint.style = Paint.Style.FILL
                paint.color = if (pr) pressedColor(fill) else fill
                c.drawCircle(cx, cy, faceR, paint)
                glyph(c, ctl.label, cx, cy, faceR * 1.0f, s.faceInk[ctl.id])
            } else {
                val base = if (ctl.color != 0) ctl.color else s.plate
                paint.style = Paint.Style.FILL
                paint.color = if (pr) pressedColor(base) else base
                if (ctl.round) c.drawCircle(cx, cy, ctl.r.width() / 2f, paint)
                else c.drawRoundRect(ctl.r, ctl.r.height() * .35f, ctl.r.height() * .35f, paint)
                val ink = inkFor(base, s.ink)
                if (ctl.label.startsWith("@")) {
                    glyph(c, ctl.label, cx, cy, ctl.r.height() * .55f, ink)
                } else {
                    val size = min(ctl.r.height() * .5f, ctl.r.width() * .9f / maxOf(1, ctl.label.length) * 1.6f)
                    centeredText(c, ctl.label, cx, cy, size, ink)
                }
            }
        }

        if (layer != -1) c.restoreToCount(layer)
        if (editMode) drawEditOverlay(c)
    }

    private val presets = arrayOf(
        intArrayOf(),
        intArrayOf(0xFF0F0C29.toInt(), 0xFF302B63.toInt(), 0xFF24C6DC.toInt()),   // Neon
        intArrayOf(0xFF42275A.toInt(), 0xFFE96443.toInt(), 0xFFFFB347.toInt()),   // Sunset
        intArrayOf(0xFF0B3D2E.toInt(), 0xFF1FA67A.toInt(), 0xFFB6F2D6.toInt()),   // Mint
        intArrayOf(0xFF02111F.toInt(), 0xFF0A4F7A.toInt(), 0xFF3BB6E8.toInt()),   // Samudra
        intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt()),                       // AMOLED
    )

    private fun drawThemeBg(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val bmp = themeBitmap
        if (themePreset == 0 && bmp != null) {
            val sc = maxOf(w / bmp.width, h / bmp.height)
            val sw = w / sc; val sh = h / sc
            srcR.set(((bmp.width - sw) / 2).toInt(), ((bmp.height - sh) / 2).toInt(),
                ((bmp.width + sw) / 2).toInt(), ((bmp.height + sh) / 2).toInt())
            bgRect.set(0f, 0f, w, h)
            c.drawBitmap(bmp, srcR, bgRect, bgPaint)
        } else {
            val cols = presets.getOrNull(themePreset)?.takeIf { it.size >= 2 } ?: intArrayOf(skin.body, skin.body)
            bgPaint.shader = android.graphics.LinearGradient(0f, 0f, w, h, cols, null, android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, bgPaint)
            bgPaint.shader = null
        }
        if (themeDim > 0f) c.drawColor((themeDim * 255).toInt() shl 24)
    }

    private fun drawEditOverlay(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * dens
        paint.pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        for (e in customEls) {
            boundsOf(e, w, h, rect)
            rect.inset(-4 * dens, -4 * dens)
            paint.color = if (e === selected) 0xFFFFD54F.toInt() else 0x66FFFFFF
            paint.strokeWidth = (if (e === selected) 3f else 1.5f) * dens
            c.drawRoundRect(rect, 10 * dens, 10 * dens, paint)
        }
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
    }

    private fun drawDpad(c: Canvas, s: Skin) {
        val r = dpadR
        val aw = r * .64f
        paint.style = Paint.Style.FILL
        paint.color = s.plate
        rect.set(dpadC.x - r, dpadC.y - aw / 2, dpadC.x + r, dpadC.y + aw / 2)
        c.drawRoundRect(rect, aw * .25f, aw * .25f, paint)
        rect.set(dpadC.x - aw / 2, dpadC.y - r, dpadC.x + aw / 2, dpadC.y + r)
        c.drawRoundRect(rect, aw * .25f, aw * .25f, paint)
        paint.color = pressedColor(s.plate)
        val up = hat == 7 || hat == 0 || hat == 1
        val right = hat in 1..3
        val downD = hat in 3..5
        val left = hat in 5..7
        if (up) { rect.set(dpadC.x - aw / 2, dpadC.y - r, dpadC.x + aw / 2, dpadC.y - aw / 4); c.drawRoundRect(rect, aw * .2f, aw * .2f, paint) }
        if (downD) { rect.set(dpadC.x - aw / 2, dpadC.y + aw / 4, dpadC.x + aw / 2, dpadC.y + r); c.drawRoundRect(rect, aw * .2f, aw * .2f, paint) }
        if (left) { rect.set(dpadC.x - r, dpadC.y - aw / 2, dpadC.x - aw / 4, dpadC.y + aw / 2); c.drawRoundRect(rect, aw * .2f, aw * .2f, paint) }
        if (right) { rect.set(dpadC.x + aw / 4, dpadC.y - aw / 2, dpadC.x + r, dpadC.y + aw / 2); c.drawRoundRect(rect, aw * .2f, aw * .2f, paint) }
        paint.color = s.ink
        val t = aw * .18f
        val o = r * .72f
        for (k in 0 until 4) {
            val dx = intArrayOf(0, 1, 0, -1)[k]
            val dy = intArrayOf(-1, 0, 1, 0)[k]
            val px = dpadC.x + dx * o
            val py = dpadC.y + dy * o
            path.reset()
            path.moveTo(px + dx * t, py + dy * t)
            path.lineTo(px - dx * t + dy * t, py - dy * t + dx * t)
            path.lineTo(px - dx * t - dy * t, py - dy * t - dx * t)
            path.close()
            c.drawPath(path, paint)
        }
    }

    private fun drawStick(c: Canvas, s: Skin, i: Int) {
        val cc = stickC[i]
        val sr = stickRs[i]
        paint.style = Paint.Style.FILL
        paint.color = mix(s.plate, s.body, .45f)
        c.drawCircle(cc.x, cc.y, sr, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3 * dens
        paint.color = s.plate
        c.drawCircle(cc.x, cc.y, sr, paint)
        paint.style = Paint.Style.FILL
        val v = stickV[i]
        val kx = cc.x + v[0] * sr * .6f
        val ky = cc.y + v[1] * sr * .6f
        paint.color = if (stickPtr[i] != -1) pressedColor(s.plate) else s.plate
        c.drawCircle(kx, ky, sr * .58f, paint)
        paint.style = Paint.Style.STROKE
        paint.color = s.ink
        paint.strokeWidth = 2 * dens
        c.drawCircle(kx, ky, sr * .36f, paint)
        paint.style = Paint.Style.FILL
    }

    // ---------- sentuhan ----------

    private fun editTouch(e: MotionEvent): Boolean {
        val w = width.toFloat()
        val h = height.toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = e.x
                val y = e.y
                var hit: El? = null
                for (el in customEls.asReversed()) {
                    boundsOf(el, w, h, rect)
                    rect.inset(-6 * dens, -6 * dens)
                    if (rect.contains(x, y)) { hit = el; break }
                }
                selected = hit
                dragging = hit != null
                if (hit != null) {
                    dragDx = x - hit.x * w
                    dragDy = y - hit.y * h
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val el = selected
                if (dragging && el != null) {
                    el.x = ((e.x - dragDx) / w).coerceIn(.02f, .98f)
                    el.y = ((e.y - dragDy) / h).coerceIn(.02f, .98f)
                    buildLayout()
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (editMode) return editTouch(e)
        val a = e.actionMasked
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_POINTER_DOWN) {
            val i = e.actionIndex
            val x = e.getX(i)
            val y = e.getY(i)
            val id = e.getPointerId(i)
            if (hypot(x - gearC.x, y - gearC.y) < gearR * 1.4f) {
                ignored.add(id)
                onMenu?.invoke()
                return true
            }
            for (k in 0..1) {
                if (stickOn[k] && stickPtr[k] == -1 && hypot(x - stickC[k].x, y - stickC[k].y) < stickRs[k] * 1.15f) {
                    stickPtr[k] = id
                    break
                }
            }
        }
        var skip = -1
        var allUp = false
        if (a == MotionEvent.ACTION_POINTER_UP) {
            skip = e.actionIndex
            val id = e.getPointerId(skip)
            ignored.remove(id)
            for (k in 0..1) if (stickPtr[k] == id) stickPtr[k] = -1
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            allUp = true
            ignored.clear()
            stickPtr[0] = -1
            stickPtr[1] = -1
        }
        recompute(e, skip, allUp)
        return true
    }

    private fun recompute(e: MotionEvent, skip: Int, allUp: Boolean) {
        java.util.Arrays.fill(down, false)
        hat = 8
        for (v in stickV) { v[0] = 0f; v[1] = 0f }
        if (!allUp) {
            for (i in 0 until e.pointerCount) {
                if (i == skip) continue
                val id = e.getPointerId(i)
                if (ignored.contains(id)) continue
                val x = e.getX(i)
                val y = e.getY(i)
                val sIdx = if (stickPtr[0] == id) 0 else if (stickPtr[1] == id) 1 else -1
                if (sIdx >= 0) {
                    var dx = (x - stickC[sIdx].x) / stickRs[sIdx]
                    var dy = (y - stickC[sIdx].y) / stickRs[sIdx]
                    val m = hypot(dx, dy)
                    if (m > 1f) { dx /= m; dy /= m }
                    stickV[sIdx][0] = dx
                    stickV[sIdx][1] = dy
                    continue
                }
                if (hasDpad) {
                    val ddx = x - dpadC.x
                    val ddy = y - dpadC.y
                    val dd = hypot(ddx, ddy)
                    if (dd < dpadR * 1.2f) {
                        if (dd > dpadR * .2f) {
                            var ang = Math.toDegrees(atan2(ddx.toDouble(), -ddy.toDouble()))
                            if (ang < 0) ang += 360.0
                            hat = ((ang + 22.5) / 45.0).toInt() % 8
                        }
                        continue
                    }
                }
                for (ctl in ctls.asReversed()) {
                    if (ctl.hit.contains(x, y)) { down[ctl.id] = true; break }
                }
            }
        }
        var mask = 0
        for (b in 0..11) if (down[b]) mask = mask or (1 shl b)
        st.buttons = mask
        st.hat = hat
        st.lx = axis(stickV[0][0]); st.ly = axis(stickV[0][1])
        st.rx = axis(stickV[1][0]); st.ry = axis(stickV[1][1])
        st.lt = if (down[Btn.L2]) 255 else 0
        st.rt = if (down[Btn.R2]) 255 else 0

        var combined = mask
        if (down[Btn.L2]) combined = combined or (1 shl 12)
        if (down[Btn.R2]) combined = combined or (1 shl 13)
        if (haptics && (combined and prevCombined.inv()) != 0) {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
        prevCombined = combined

        val r = st.toReport()
        if (!r.contentEquals(lastReport)) {
            lastReport = r
            onReport?.invoke(r)
        }
        invalidate()
    }

    private fun axis(v: Float): Int {
        if (abs(v) < .08f) return 0
        return (v * 127f).roundToInt().coerceIn(-127, 127)
    }
}
