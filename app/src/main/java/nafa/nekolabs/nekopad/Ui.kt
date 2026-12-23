package nafa.nekolabs.nekopad

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/** Kumpulan komponen UI kecil supaya menu terasa hidup (kartu, pil, chip, animasi). */
object Ui {
    val BG1 = 0xFF12121C.toInt()
    val BG2 = 0xFF1E1B3A.toInt()
    val CARD = 0xFF23233A.toInt()
    val TEXT = 0xFFF2F2FA.toInt()
    val SUB = 0xFF9A9AB8.toInt()
    val ACCENTS = intArrayOf(0xFF4F8BFF.toInt(), 0xFF22C55E.toInt(), 0xFFA855F7.toInt(), 0xFFF97316.toInt(), 0xFFEC4899.toInt())

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun round(color: Int, r: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = r
        if (stroke > 0) setStroke(stroke, strokeColor)
    }

    fun pageBg() = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(BG1, BG2))

    fun text(c: Context, t: String, size: Float = 14f, bold: Boolean = false, color: Int = TEXT) =
        TextView(c).apply {
            text = t; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    /** Efek tekan: mengecil sedikit lalu memantul kembali. */
    fun pressable(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(.93f).scaleY(.93f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(OvershootInterpolator(3f)).start()
            }
            false
        }
    }

    fun pill(c: Context, label: String, accent: Int, onClick: () -> Unit) = TextView(c).apply {
        text = label; textSize = 14f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
        gravity = android.view.Gravity.CENTER
        setPadding(dp(c, 18), dp(c, 11), dp(c, 18), dp(c, 11))
        background = round(accent, dp(c, 24).toFloat())
        isClickable = true
        setOnClickListener { onClick() }
        pressable(this)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(c, 6) }
    }

    fun ghost(c: Context, label: String, onClick: () -> Unit) = pill(c, label, 0xFF3A3A58.toInt(), onClick)

    fun chip(c: Context, label: String, selected: Boolean, accent: Int, onClick: () -> Unit) = TextView(c).apply {
        text = label; textSize = 13f
        setTextColor(if (selected) Color.WHITE else SUB)
        setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
        setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8))
        background = round(if (selected) accent else 0xFF2E2E4A.toInt(), dp(c, 20).toFloat())
        setOnClickListener { onClick() }
        pressable(this)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { rightMargin = dp(c, 8) }
    }

    fun card(c: Context, title: String, accent: Int): LinearLayout {
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = round(CARD, dp(c, 18).toFloat())
            setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = dp(c, 12) }
        }
        val head = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        head.addView(View(c).apply {
            background = round(accent, dp(c, 3).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(c, 5), dp(c, 20)).apply { rightMargin = dp(c, 10) }
        })
        head.addView(text(c, title, 17f, true))
        box.addView(head)
        return box
    }

    fun note(c: Context, t: String) = text(c, t, 12f, false, SUB).apply { setPadding(0, dp(c, 4), 0, dp(c, 4)) }

    fun toggle(c: Context, label: String, on: Boolean, accent: Int, onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(c, 6), 0, dp(c, 6)) }
        row.addView(text(c, label, 14f).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        row.addView(Switch(c).apply {
            isChecked = on
            try {
                val cs = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(accent, 0xFF777790.toInt()))
                thumbTintList = cs
                trackTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf((accent and 0x00FFFFFF) or 0x66000000, 0x44777790))
            } catch (_: Throwable) {}
            setOnCheckedChangeListener { _, v -> onChange(v) }
        })
        return row
    }

    fun slider(c: Context, label: String, value: Int, max: Int, accent: Int, onChange: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(c, 4), 0, dp(c, 2)) }
        val t = text(c, "$label: $value%", 13f, false, SUB)
        box.addView(t)
        box.addView(SeekBar(c).apply {
            this.max = max; progress = value
            try {
                progressTintList = android.content.res.ColorStateList.valueOf(accent)
                thumbTintList = android.content.res.ColorStateList.valueOf(accent)
            } catch (_: Throwable) {}
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { t.text = "$label: $p%"; if (u) onChange(p) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        return box
    }

    /** Kartu muncul berurutan: naik sambil memudar. */
    fun stagger(parent: ViewGroup) {
        for (i in 0 until parent.childCount) {
            val v = parent.getChildAt(i)
            v.alpha = 0f
            v.translationY = dp(parent.context, 40).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(60L * i + 80).setDuration(380)
                .setInterpolator(DecelerateInterpolator(2f)).start()
        }
    }

    fun slideUp(v: View) {
        v.translationY = v.resources.displayMetrics.heightPixels.toFloat()
        ObjectAnimator.ofFloat(v, "translationY", 0f).apply { duration = 350; interpolator = DecelerateInterpolator(2f); start() }
    }
}
