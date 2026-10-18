package com.gahmed.markethours

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

inline fun <reified T : Any> Context.systemService(): T = getSystemService(T::class.java) as T

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

fun Context.toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

/** The theme's main text colour (dark on light, light on dark). */
fun Context.textColor(): Int {
    val tv = TypedValue()
    theme.resolveAttribute(android.R.attr.textColorPrimary, tv, true)
    return if (tv.resourceId != 0) getColor(tv.resourceId) else tv.data
}

/**
 * Android 15+ draws every app behind the status and navigation bars.
 * Pad the screen's content so nothing hides underneath them.
 */
fun View.padForSystemBars() {
    if (Build.VERSION.SDK_INT < 35) return
    val left = paddingLeft
    val top = paddingTop
    val right = paddingRight
    val bottom = paddingBottom
    setOnApplyWindowInsetsListener { view, insets ->
        val bars = insets.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
        )
        view.setPadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom)
        insets
    }
    requestApplyInsets()
}

fun Context.label(
    text: CharSequence,
    size: Float = 15f,
    bold: Boolean = false,
    alpha: Float = 1f,
    color: Int? = null,
    top: Int = 0,
): TextView = TextView(this).apply {
    this.text = text
    textSize = size
    if (bold) setTypeface(typeface, Typeface.BOLD)
    this.alpha = alpha
    color?.let { setTextColor(it) }
    if (top > 0) setPadding(0, dp(top), 0, 0)
}

fun Context.column(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

fun Context.row(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}

fun LinearLayout.addWeighted(view: View, weight: Float = 1f) =
    addView(view, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight))

/** A tappable bell: "Open 🔔". */
fun Context.bell(caption: String, mode: AlertMode, onTap: () -> Unit): TextView = TextView(this).apply {
    text = if (caption.isEmpty()) mode.icon else "$caption ${mode.icon}"
    textSize = if (caption.isEmpty()) 22f else 14f
    gravity = Gravity.CENTER
    minWidth = dp(48)
    minHeight = dp(44)
    setPadding(dp(8), 0, dp(8), 0)
    alpha = if (mode == AlertMode.OFF) 0.55f else 1f
    contentDescription = "$caption: ${mode.word}"
    setBackgroundResource(android.R.drawable.list_selector_background)
    setOnClickListener { onTap() }
}

/**
 * A 24-hour bar chart of today's forex sessions on the chosen clock, with a line at "now".
 */
class TimelineView(context: Context) : View(context) {

    class Bar(val label: String, val color: Int, val ranges: List<ClosedFloatingPointRange<Float>>)

    var bars: List<Bar> = emptyList()
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    /** Where "now" is, as a fraction of the day, or null to hide the line. */
    var now: Float? = null
        set(value) {
            field = value
            invalidate()
        }

    private val rowHeight = context.dp(26)
    private val axisHeight = context.dp(18)
    private val textColor = context.textColor()
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint().apply {
        color = textColor
        alpha = 40
        strokeWidth = context.dp(1).toFloat()
    }
    private val nowPaint = Paint().apply {
        color = StateText.RED
        strokeWidth = context.dp(2).toFloat()
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = context.dp(11).toFloat()
        typeface = Typeface.DEFAULT_BOLD
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        alpha = 160
        textSize = context.dp(10).toFloat()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, bars.size * rowHeight + axisHeight)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val chartBottom = (bars.size * rowHeight).toFloat()
        for (h in 0..24 step 3) {
            val x = w * h / 24f
            canvas.drawLine(x, 0f, x, chartBottom, gridPaint)
            if (h < 24) canvas.drawText(String.format(java.util.Locale.US, "%02d", h), x + context.dp(2), chartBottom + axisHeight - context.dp(5), axisPaint)
        }
        val pad = context.dp(3).toFloat()
        val radius = context.dp(5).toFloat()
        bars.forEachIndexed { i, bar ->
            val top = i * rowHeight + pad
            val bottom = (i + 1) * rowHeight - pad
            barPaint.color = bar.color
            for (r in bar.ranges) {
                val rect = RectF(w * r.start, top, w * r.endInclusive, bottom)
                canvas.drawRoundRect(rect, radius, radius, barPaint)
                val textWidth = labelPaint.measureText(bar.label)
                if (rect.width() > textWidth + pad * 3) {
                    canvas.drawText(bar.label, rect.left + pad * 2, bottom - (bottom - top - labelPaint.textSize) / 2 - pad / 2, labelPaint)
                }
            }
        }
        now?.let { canvas.drawLine(w * it, 0f, w * it, chartBottom, nowPaint) }
    }
}
