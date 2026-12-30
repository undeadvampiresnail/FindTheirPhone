package app.findtheirphone

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.Button
import kotlin.math.hypot
import kotlin.math.min

/**
 * The big round button. A line runs around it while it is still calling the
 * other phone, and the bell only sends ripples out once that phone is ringing.
 * For a loud ring it is red and has to be held down, so a stray tap does nothing.
 */
class RingDisc(context: Context) : View(context) {
    enum class Mode(val word: String) { IDLE("Ring"), CALLING("Cancel"), RINGING("Stop"), HOLD("Hold") }

    var mode = Mode.IDLE
        set(value) {
            if (field == value) return
            field = value
            val loud = value == Mode.HOLD
            contentDescription = if (loud) "Ring now" else words()
            fill.color = context.getColor(if (loud) R.color.loud else R.color.bell)
            line.color = context.getColor(if (loud) R.color.loud else R.color.blue)
            val ink = context.getColor(if (loud) R.color.on_loud else R.color.bell_ink)
            bell.setTint(ink)
            letters.color = ink
            move()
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
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 6 * resources.displayMetrics.density
        color = context.getColor(R.color.blue)
    }
    private var wave = 0f
    private var motion: ValueAnimator? = null

    init {
        isClickable = true
        isFocusable = true
        contentDescription = words()
    }

    /** Called when the button was held down long enough in [Mode.HOLD]. */
    var onHeld: (() -> Unit)? = null
    private var heldSince = 0L
    private val holding = object : Runnable {
        override fun run() {
            if (heldSince == 0L) return
            if (SystemClock.uptimeMillis() - heldSince < HOLD_MS) {
                invalidate()
                postOnAnimation(this)
            } else {
                letGo()
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onHeld?.invoke()
            }
        }
    }

    private fun letGo() {
        heldSince = 0
        isPressed = false
        removeCallbacks(holding)
        invalidate()
    }

    private fun onHold(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Otherwise a finger that moves a little scrolls the page and ends the hold.
                parent?.requestDisallowInterceptTouchEvent(true)
                heldSince = SystemClock.uptimeMillis()
                isPressed = true
                postOnAnimation(holding)
            }
            MotionEvent.ACTION_MOVE -> if (heldSince > 0 && outside(event)) letGo()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> letGo()
        }
        return true
    }

    private fun outside(event: MotionEvent) = hypot(event.x - width / 2f, event.y - height / 2f) > height / 2f * 0.8f

    private fun words() = mode.word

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
        if (mode == Mode.HOLD) {
            val ring = outer * 0.8f
            val part = if (heldSince == 0L) 0f else ((SystemClock.uptimeMillis() - heldSince) / HOLD_MS.toFloat()).coerceAtMost(1f)
            line.alpha = 60
            canvas.drawCircle(x, y, ring, line)
            line.alpha = 255
            if (part > 0) canvas.drawArc(x - ring, y - ring, x + ring, y + ring, -90f, 360 * part, false, line)
        } else if (mode == Mode.CALLING) {
            val ring = outer * 0.8f
            line.alpha = 50
            canvas.drawCircle(x, y, ring, line)
            line.alpha = 255
            canvas.drawArc(x - ring, y - ring, x + ring, y + ring, wave * 720 - 90, 90f, false, line)
        } else if (motion != null) {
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
        (if (mode == Mode.IDLE || mode == Mode.HOLD) bell else stop).apply {
            setBounds((x - icon).toInt(), (top - icon).toInt(), (x + icon).toInt(), (top + icon).toInt())
            draw(canvas)
        }
        letters.textSize = disc * 0.34f * pressed
        canvas.drawText(words(), x, y + disc * 0.56f, letters)
    }

    /** Only the disc itself takes a tap, not the empty corners beside it. */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN && outside(event)) return false
        if (mode == Mode.HOLD) return onHold(event)
        return super.onTouchEvent(event)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        move()
    }

    override fun onDetachedFromWindow() {
        motion?.cancel()
        motion = null
        letGo()
        super.onDetachedFromWindow()
    }

    private fun move() {
        motion?.cancel()
        motion = null
        // Someone who turned animations off sees a still picture instead.
        if (mode == Mode.IDLE || mode == Mode.HOLD || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) return
        motion = ValueAnimator.ofFloat(0f, 1f).apply {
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
        private const val HOLD_MS = 1_500L
    }
}
