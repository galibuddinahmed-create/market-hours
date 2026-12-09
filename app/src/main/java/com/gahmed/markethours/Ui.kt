package com.gahmed.markethours

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

inline fun <reified T : Any> Context.systemService(): T = getSystemService(T::class.java) as T

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

fun Context.dpf(value: Int): Float = value * resources.displayMetrics.density

fun Context.toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

fun Context.themeColor(attrRes: Int): Int {
    val tv = TypedValue()
    check(theme.resolveAttribute(attrRes, tv, true)) { "Missing theme attribute $attrRes" }
    return if (tv.resourceId != 0) getColor(tv.resourceId) else tv.data
}

fun Activity.applyAppTheme(): ThemeMode {
    val mode = Prefs(this).themeMode
    setTheme(when (mode) {
        ThemeMode.DARK -> R.style.AppTheme_Dark
        ThemeMode.LIGHT -> R.style.AppTheme_Light
        ThemeMode.SYSTEM -> R.style.AppTheme_System
    })
    return mode
}

/** The theme's main text colour (dark on light, light on dark). */
fun Context.textColor(): Int = themeColor(android.R.attr.textColorPrimary)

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

fun View.padSystemBarsTop() {
    if (Build.VERSION.SDK_INT < 35) return
    val left = paddingLeft
    val top = paddingTop
    val right = paddingRight
    val bottom = paddingBottom
    setOnApplyWindowInsetsListener { view, insets ->
        val bars = insets.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        )
        view.setPadding(left + bars.left, top + bars.top, right + bars.right, bottom)
        insets
    }
    requestApplyInsets()
}

fun View.padSystemBarsBottom() {
    if (Build.VERSION.SDK_INT < 35) return
    val left = paddingLeft
    val top = paddingTop
    val right = paddingRight
    val bottom = paddingBottom
    setOnApplyWindowInsetsListener { view, insets ->
        val bars = insets.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
        )
        view.setPadding(left + bars.left, top, right + bars.right, bottom + bars.bottom)
        insets
    }
    requestApplyInsets()
}

fun Context.roundedBg(
    fill: Int,
    radiusDp: Int = 14,
    strokeColor: Int? = null,
    strokeDp: Int = 1,
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = dpf(radiusDp)
    setColor(fill)
    if (strokeColor != null) setStroke(dp(strokeDp).coerceAtLeast(1), strokeColor)
}

fun Context.rippleBg(
    fill: Int,
    radiusDp: Int = 14,
    strokeColor: Int? = null,
    strokeDp: Int = 1,
): RippleDrawable {
    val content = roundedBg(fill, radiusDp, strokeColor, strokeDp)
    val mask = roundedBg(Color.WHITE, radiusDp)
    return RippleDrawable(ColorStateList.valueOf(themeColor(R.attr.mhRipple)), content, mask)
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
    setTextColor(color ?: themeColor(R.attr.mhTextPrimary))
    if (top > 0) setPadding(0, dp(top), 0, 0)
}

fun Context.column(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

fun Context.row(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}

fun LinearLayout.addWeighted(view: View, weight: Float = 1f) =
    addView(view, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight))

fun Context.cardSurface(
    paddingH: Int = 14,
    paddingV: Int = 14,
    radiusDp: Int = 16,
    fill: Int = themeColor(R.attr.mhSurface),
    stroke: Int? = themeColor(R.attr.mhBorder),
    clickable: Boolean = false,
): LinearLayout = column().apply {
    setPadding(dp(paddingH), dp(paddingV), dp(paddingH), dp(paddingV))
    background = if (clickable) rippleBg(fill, radiusDp, stroke) else roundedBg(fill, radiusDp, stroke)
}

fun Context.sectionHeader(text: String, topDp: Int = 18): TextView = TextView(this).apply {
    this.text = text.uppercase()
    textSize = 11.5f
    letterSpacing = 0.08f
    setTypeface(typeface, Typeface.BOLD)
    setTextColor(themeColor(R.attr.mhTextMuted))
    setPadding(dp(4), dp(topDp), dp(4), dp(8))
}

fun Context.badge(
    text: String,
    textColor: Int,
    bgColor: Int,
    strokeColor: Int? = null,
    sizeSp: Float = 11f,
    bold: Boolean = true,
): TextView = TextView(this).apply {
    this.text = text
    textSize = sizeSp
    if (bold) setTypeface(typeface, Typeface.BOLD)
    setTextColor(textColor)
    gravity = Gravity.CENTER
    setPadding(dp(8), dp(3), dp(8), dp(3))
    background = roundedBg(bgColor, radiusDp = 999, strokeColor = strokeColor)
}

fun Context.pillButton(
    text: String,
    primary: Boolean = false,
    danger: Boolean = false,
    compact: Boolean = false,
    iconRes: Int? = null,
    onClick: () -> Unit,
): TextView = TextView(this).apply {
    this.text = text
    textSize = if (compact) 13f else 14f
    setTypeface(typeface, Typeface.BOLD)
    gravity = Gravity.CENTER
    minHeight = dp(if (compact) 36 else 44)
    val padH = dp(if (compact) 12 else 16)
    val padV = dp(if (compact) 6 else 10)
    setPadding(padH, padV, padH, padV)

    val fill: Int
    val stroke: Int?
    val fg: Int
    when {
        danger -> {
            fill = themeColor(R.attr.mhProblem)
            stroke = null
            fg = Color.WHITE
        }
        primary -> {
            fill = themeColor(R.attr.mhBrand)
            stroke = null
            fg = themeColor(R.attr.mhBrandOn)
        }
        else -> {
            fill = themeColor(R.attr.mhSurfaceAlt)
            stroke = themeColor(R.attr.mhBorder)
            fg = themeColor(R.attr.mhTextPrimary)
        }
    }
    setTextColor(fg)
    background = rippleBg(fill, radiusDp = if (compact) 10 else 12, strokeColor = stroke)
    if (iconRes != null) {
        val drawable = getDrawable(iconRes)?.mutate()
        if (drawable != null) {
            val size = dp(16)
            drawable.setBounds(0, 0, size, size)
            drawable.setTint(fg)
            setCompoundDrawablesRelative(drawable, null, null, null)
            compoundDrawablePadding = dp(6)
        }
    }
    setOnClickListener { onClick() }
}

fun Context.iconButton(
    iconRes: Int,
    contentDesc: String,
    tintColor: Int = themeColor(R.attr.mhTextSecondary),
    onClick: () -> Unit,
): ImageView = ImageView(this).apply {
    setImageResource(iconRes)
    imageTintList = ColorStateList.valueOf(tintColor)
    contentDescription = contentDesc
    scaleType = ImageView.ScaleType.CENTER
    val size = dp(44)
    layoutParams = LinearLayout.LayoutParams(size, size)
    background = rippleBg(Color.TRANSPARENT, radiusDp = 22)
    setOnClickListener { onClick() }
}

fun Context.hairline(verticalMarginDp: Int = 0): View = View(this).apply {
    setBackgroundColor(themeColor(R.attr.mhBorder))
    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
        if (verticalMarginDp > 0) {
            topMargin = dp(verticalMarginDp)
            bottomMargin = dp(verticalMarginDp)
        }
    }
}

fun Context.topBar(title: String, onBack: () -> Unit): LinearLayout = column().apply {
    setBackgroundColor(themeColor(R.attr.mhSurface))
    padSystemBarsTop()
    val bar = row().apply {
        setPadding(dp(6), dp(8), dp(16), dp(8))
        addView(iconButton(R.drawable.ic_back, "Back", themeColor(R.attr.mhTextPrimary), onBack))
        addWeighted(label(title, 20f, bold = true).apply {
            setPadding(dp(4), 0, 0, 0)
        })
    }
    addView(bar)
    addView(hairline())
}

/** A tappable bell pill: "Open 🔔" or compact "🔔". */
fun Context.bell(
    caption: String,
    mode: AlertMode,
    inherited: Boolean = false,
    onTap: () -> Unit,
): TextView = TextView(this).apply {
    text = if (caption.isEmpty()) mode.icon else "$caption  ${mode.icon}"
    textSize = if (caption.isEmpty()) 17f else 13f
    if (mode != AlertMode.OFF) setTypeface(typeface, Typeface.BOLD)
    gravity = Gravity.CENTER
    minWidth = dp(if (caption.isEmpty()) 44 else 88)
    minHeight = dp(38)
    setPadding(dp(if (caption.isEmpty()) 10 else 12), dp(6), dp(if (caption.isEmpty()) 10 else 12), dp(6))

    val fill: Int
    val stroke: Int
    val fg: Int
    when (mode) {
        AlertMode.OFF -> {
            fill = themeColor(R.attr.mhSurfaceAlt)
            stroke = themeColor(R.attr.mhBorder)
            fg = themeColor(R.attr.mhTextMuted)
        }
        AlertMode.NOTIFY -> {
            fill = themeColor(R.attr.mhBrandSoft)
            stroke = themeColor(R.attr.mhBrandStroke)
            fg = themeColor(R.attr.mhBrand)
        }
        AlertMode.ALARM -> {
            fill = themeColor(R.attr.mhWarningSoft)
            stroke = themeColor(R.attr.mhWarningStroke)
            fg = themeColor(R.attr.mhWarning)
        }
    }
    setTextColor(fg)
    background = rippleBg(fill, radiusDp = 10, strokeColor = stroke)
    alpha = when {
        inherited && mode == AlertMode.OFF -> 0.5f
        inherited -> 0.65f
        else -> 1f
    }
    contentDescription = if (caption.isEmpty()) mode.word else "$caption: ${mode.word}"
    setOnClickListener { onTap() }
}

/**
 * A 24-hour bar chart of today's forex sessions on the chosen clock, with a live "now" marker.
 */
class TimelineView(context: Context) : View(context) {

    class Bar(
        val label: String,
        val color: Int,
        val ranges: List<ClosedFloatingPointRange<Float>>,
        val open: Boolean = true,
    )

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

    private val topSpace = context.dp(10)
    private val rowHeight = context.dp(30)
    private val axisHeight = context.dp(22)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.themeColor(R.attr.mhSurfaceAlt)
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint().apply {
        color = context.themeColor(R.attr.mhBorder)
        strokeWidth = context.dpf(1).coerceAtLeast(1f)
    }
    private val nowGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.themeColor(R.attr.mhProblem)
        alpha = 48
        strokeWidth = context.dpf(6)
    }
    private val nowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.themeColor(R.attr.mhProblem)
        strokeWidth = context.dpf(2)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = context.dpf(11)
        typeface = Typeface.DEFAULT_BOLD
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.themeColor(R.attr.mhTextMuted)
        textSize = context.dpf(10)
        fontFeatureSettings = "tnum"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, topSpace + bars.size * rowHeight + axisHeight)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        if (w <= 0f) return
        val chartTop = topSpace.toFloat()
        val chartBottom = (topSpace + bars.size * rowHeight).toFloat()
        val pad = context.dpf(4)
        val fm = labelPaint.fontMetrics

        // Row track slots behind session pills.
        for (i in bars.indices) {
            val top = chartTop + i * rowHeight + pad
            val bottom = chartTop + (i + 1) * rowHeight - pad
            val radius = (bottom - top) / 2f
            canvas.drawRoundRect(RectF(0f, top, w, bottom), radius, radius, trackPaint)
        }

        // 3-hour vertical gridlines and axis labels.
        val axisY = chartBottom + context.dpf(14)
        for (h in 0..24 step 3) {
            val x = w * h / 24f
            canvas.drawLine(x, chartTop, x, chartBottom, gridPaint)
            if (h < 24) {
                axisPaint.textAlign = if (h == 0) Paint.Align.LEFT else Paint.Align.CENTER
                val labelX = if (h == 0) x + context.dpf(2) else x
                canvas.drawText(String.format(java.util.Locale.US, "%02d", h), labelX, axisY, axisPaint)
            }
        }

        // Session bars.
        bars.forEachIndexed { i, bar ->
            val top = chartTop + i * rowHeight + pad
            val bottom = chartTop + (i + 1) * rowHeight - pad
            val radius = (bottom - top) / 2f
            barPaint.color = bar.color
            barPaint.alpha = if (bar.open) 255 else 190
            val textCenterY = (top + bottom) / 2f - (fm.ascent + fm.descent) / 2f
            for (r in bar.ranges) {
                val rect = RectF(w * r.start, top, w * r.endInclusive, bottom)
                if (rect.width() <= 0f) continue
                canvas.drawRoundRect(rect, radius, radius, barPaint)
                val textWidth = labelPaint.measureText(bar.label)
                if (rect.width() > textWidth + context.dpf(12)) {
                    canvas.drawText(bar.label, rect.left + context.dpf(8), textCenterY, labelPaint)
                }
            }
        }

        // Glowing "now" line with top dot cap.
        now?.let { frac ->
            val nx = (w * frac).coerceIn(context.dpf(2), w - context.dpf(2))
            canvas.drawLine(nx, chartTop, nx, chartBottom, nowGlowPaint)
            canvas.drawLine(nx, chartTop, nx, chartBottom, nowPaint)
            canvas.drawCircle(nx, chartTop - context.dpf(3), context.dpf(4), nowPaint)
        }
    }
}
