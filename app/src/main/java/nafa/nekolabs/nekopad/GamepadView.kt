package nafa.nekolabs.nekopad

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

class GamepadView(ctx: Context) : View(ctx) {

    var skin: Skin = Skins.all[3]
        set(v) { field = v; buildLayout(); invalidate() }
    var status: String = ""
        set(v) { field = v; postInvalidate() }
    var haptics = true
    var onMenu: (() -> Unit)? = null
    var onReport: ((ByteArray) -> Unit)? = null

    private class Ctl(val id: Int, val label: String, val r: RectF, val round: Boolean) {
        val hit = RectF()
    }

    private val ctls = ArrayList<Ctl>()
    private val dens = resources.displayMetrics.density
    private val dpadC = PointF()
    private var dpadR = 0f
    private val stickC = arrayOf(PointF(), PointF())
    private var stickR = 0f
    private var hasSticks = false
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

    fun currentReport(): ByteArray = st.toReport()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        buildLayout()
    }

    private fun add(id: Int, label: String, cx: Float, cy: Float, hw: Float, hh: Float, round: Boolean) {
        val c = Ctl(id, label, RectF(cx - hw, cy - hh, cx + hw, cy + hh), round)
        c.hit.set(c.r)
        c.hit.inset(-8 * dens, -8 * dens)
        ctls.add(c)
    }

    private fun buildLayout() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        ctls.clear()
        val s = skin
        hasSticks = s.arrange != Arrange.DIGITAL

        // bahu
        s.l2?.let { add(Btn.L2, it, .11f * w, .075f * h, .08f * w, .05f * h, false) }
        s.r2?.let { add(Btn.R2, it, .89f * w, .075f * h, .08f * w, .05f * h, false) }
        val shY = if (s.l2 != null) .17f * h else .10f * h
        add(Btn.L1, s.l1, .11f * w, shY, .08f * w, .04f * h, false)
        add(Btn.R1, s.r1, .89f * w, shY, .08f * w, .04f * h, false)

        val ux = .17f * w
        val uy = .56f * h
        val lowY = .82f * h
        stickR = .16f * h
        when (s.arrange) {
            Arrange.PS -> {
                dpadC.set(ux, uy); dpadR = .22f * h
                stickC[0].set(.36f * w, lowY); stickC[1].set(.64f * w, lowY)
            }
            Arrange.XBOX -> {
                stickC[0].set(ux, uy); stickC[1].set(.64f * w, lowY)
                dpadC.set(.36f * w, lowY); dpadR = .15f * h
            }
            Arrange.DIGITAL -> {
                dpadC.set(ux, uy); dpadR = .22f * h
            }
        }

        // tombol face
        val fx = .83f * w
        val fy = .56f * h
        val d = .15f * h
        faceR = .085f * h
        add(Btn.S, s.face[0], fx, fy + d, faceR, faceR, true)
        add(Btn.E, s.face[1], fx + d, fy, faceR, faceR, true)
        add(Btn.W, s.face[2], fx - d, fy, faceR, faceR, true)
        add(Btn.N, s.face[3], fx, fy - d, faceR, faceR, true)

        // L3 / R3
        if (hasSticks) {
            val off = stickR * 1.55f
            add(Btn.L3, "L3", stickC[0].x, stickC[0].y - off, .04f * h, .04f * h, true)
            add(Btn.R3, "R3", stickC[1].x, stickC[1].y - off, .04f * h, .04f * h, true)
        }

        // tengah
        s.select?.let { add(Btn.SELECT, it, .42f * w, .42f * h, .035f * w, .035f * h, false) }
        s.start?.let { add(Btn.START, it, .58f * w, .42f * h, .035f * w, .035f * h, false) }
        s.home?.let { add(Btn.HOME, it, .5f * w, .28f * h, .05f * h, .05f * h, true) }
        s.share?.let { add(Btn.SHARE, it, .5f * w, .56f * h, .045f * h, .045f * h, true) }

        gearC.set(.5f * w, .07f * h)
        gearR = .045f * h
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
        c.drawColor(s.body)

        // status
        val lines = status.split("\n")
        for (i in lines.indices) {
            centeredText(c, lines[i], width / 2f, .15f * h + i * .05f * h, .035f * h, mix(s.ink, s.body, .35f))
        }

        // tombol gigi
        paint.style = Paint.Style.FILL
        paint.color = s.plate
        c.drawCircle(gearC.x, gearC.y, gearR, paint)
        paint.color = s.ink
        for (i in -1..1) {
            rect.set(gearC.x - gearR * .5f, gearC.y + i * gearR * .35f - gearR * .07f,
                gearC.x + gearR * .5f, gearC.y + i * gearR * .35f + gearR * .07f)
            c.drawRect(rect, paint)
        }

        drawDpad(c, s)
        if (hasSticks) { drawStick(c, s, 0); drawStick(c, s, 1) }

        for (ctl in ctls) {
            val pr = down[ctl.id]
            val cx = ctl.r.centerX()
            val cy = ctl.r.centerY()
            if (ctl.id in 0..3) {
                val fill = s.faceFill[ctl.id]
                paint.style = Paint.Style.FILL
                paint.color = if (pr) pressedColor(fill) else fill
                c.drawCircle(cx, cy, faceR, paint)
                glyph(c, ctl.label, cx, cy, faceR * 1.0f, s.faceInk[ctl.id])
            } else {
                paint.style = Paint.Style.FILL
                paint.color = if (pr) pressedColor(s.plate) else s.plate
                if (ctl.round) c.drawCircle(cx, cy, ctl.r.width() / 2f, paint)
                else c.drawRoundRect(ctl.r, ctl.r.height() * .35f, ctl.r.height() * .35f, paint)
                val size = min(ctl.r.height() * .5f, ctl.r.width() * .9f / maxOf(1, ctl.label.length) * 1.6f)
                centeredText(c, ctl.label, cx, cy, size, s.ink)
            }
        }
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
        val hi = pressedColor(s.plate)
        paint.color = hi
        val up = hat == 7 || hat == 0 || hat == 1
        val right = hat in 1..3
        val downD = hat in 3..5
        val left = hat in 5..7
        if (up) { rect.set(dpadC.x - aw / 2, dpadC.y - r, dpadC.x + aw / 2, dpadC.y - aw / 4); c.drawRoundRect(rect, aw * .2f, aw * .2f, paint) }
        if (downD) { rect.set(dpadC.x - aw / 2, dpadC.y + aw / 4, dpadC.x + aw / 2, dpadC.y + r); c.drawRoundRect(rect, aw * .2f, aw * .2f, paint) }
        if (left) { rect.set(dpadC.x - r, dpadC.y - aw / 2, dpadC.x - aw / 4, dpadC.y + aw / 2); c.drawRoundRect(rect, aw * .2f, aw * .2f, paint) }
        if (right) { rect.set(dpadC.x + aw / 4, dpadC.y - aw / 2, dpadC.x + r, dpadC.y + aw / 2); c.drawRoundRect(rect, aw * .2f, aw * .2f, paint) }
        // tanda panah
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
        paint.style = Paint.Style.FILL
        paint.color = mix(s.plate, s.body, .45f)
        c.drawCircle(cc.x, cc.y, stickR, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3 * dens
        paint.color = s.plate
        c.drawCircle(cc.x, cc.y, stickR, paint)
        paint.style = Paint.Style.FILL
        val v = stickV[i]
        val kx = cc.x + v[0] * stickR * .6f
        val ky = cc.y + v[1] * stickR * .6f
        paint.color = if (stickPtr[i] != -1) pressedColor(s.plate) else s.plate
        c.drawCircle(kx, ky, stickR * .58f, paint)
        paint.style = Paint.Style.STROKE
        paint.color = s.ink
        paint.strokeWidth = 2 * dens
        c.drawCircle(kx, ky, stickR * .36f, paint)
        paint.style = Paint.Style.FILL
    }

    // ---------- sentuhan ----------

    override fun onTouchEvent(e: MotionEvent): Boolean {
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
            if (hasSticks) {
                for (k in 0..1) {
                    if (stickPtr[k] == -1 && hypot(x - stickC[k].x, y - stickC[k].y) < stickR * 1.15f) {
                        stickPtr[k] = id
                        break
                    }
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
                    var dx = (x - stickC[sIdx].x) / stickR
                    var dy = (y - stickC[sIdx].y) / stickR
                    val m = hypot(dx, dy)
                    if (m > 1f) { dx /= m; dy /= m }
                    stickV[sIdx][0] = dx
                    stickV[sIdx][1] = dy
                    continue
                }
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
                for (ctl in ctls) {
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
