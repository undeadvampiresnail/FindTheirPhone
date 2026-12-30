package app.findtheirphone

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.Button
import kotlin.math.hypot
import kotlin.math.min

/** The big round button: a bell that sends ripples out while a phone is ringing. */
class RingDisc(context: Context) : View(context) {
    /** While true it is a Stop button and the ripples move. */
    var calling = false
        set(value) {
            if (field == value) return
            field = value
            contentDescription = words()
            animateRipples()
            invalidate()
        }

    private val bell: Drawable = context.getDrawable(R.drawable.ic_ring)!!.mutate().apply { setTint(context.getColor(R.color.bell_ink)) }
    private val stop: Drawable = context.getDrawable(R.drawable.ic_stop)!!.mutate().apply { setTint(context.getColor(R.color.bell_ink)) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.bell) }
    private val focusLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3 * resources.displayMetrics.density
        color = context.getColor(R.color.blue)
    }
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.bell_ink)
        typeface = resources.getFont(R.font.rubik_semibold)
        textAlign = Paint.Align.CENTER
    }
    private var wave = 0f
    private var ripples: ValueAnimator? = null

    init {
        isClickable = true
        isFocusable = true
        contentDescription = words()
    }

    private fun words() = if (calling) "Stop" else "Ring"

    /** As wide as the page, but never so tall that it pushes the controls off a small screen. */
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        val tallest = (resources.displayMetrics.heightPixels * 0.42f).toInt()
        val side = min(min(width, tallest), (340 * resources.displayMetrics.density).toInt())
        setMeasuredDimension(width, side)
    }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val outer = height / 2f
        val disc = outer * DISC
        if (ripples != null) {
            for (i in 0 until 3) {
                val part = (wave + i / 3f) % 1f
                fill.alpha = (120 * (1 - part)).toInt()
                canvas.drawCircle(x, y, disc + (outer - disc) * part, fill)
            }
        } else {
            fill.alpha = 45
            canvas.drawCircle(x, y, outer * 0.97f, fill)
            fill.alpha = 90
            canvas.drawCircle(x, y, outer * 0.8f, fill)
        }
        fill.alpha = 255
        val pressed = if (isPressed) 0.95f else 1f
        canvas.drawCircle(x, y, disc * pressed, fill)
        if (isFocused && !isInTouchMode) canvas.drawCircle(x, y, disc + focusLine.strokeWidth * 2, focusLine)

        val icon = (disc * 0.36f * pressed).toInt()
        val top = y - disc * 0.2f
        (if (calling) stop else bell).apply {
            setBounds((x - icon).toInt(), (top - icon).toInt(), (x + icon).toInt(), (top + icon).toInt())
            draw(canvas)
        }
        letters.textSize = disc * 0.34f * pressed
        canvas.drawText(words(), x, y + disc * 0.56f, letters)
    }

    /** Only the disc itself takes a tap, not the empty corners beside it. */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN && hypot(event.x - width / 2f, event.y - height / 2f) > height / 2f * 0.8f) return false
        return super.onTouchEvent(event)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animateRipples()
    }

    override fun onDetachedFromWindow() {
        ripples?.cancel()
        ripples = null
        super.onDetachedFromWindow()
    }

    private fun animateRipples() {
        ripples?.cancel()
        ripples = null
        // Someone who turned animations off sees still rings instead.
        if (!calling || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) return
        ripples = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3_000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                wave = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    companion object {
        private const val DISC = 0.6f
    }
}
