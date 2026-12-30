package app.findtheirphone

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The pieces the app's screens are built from, stacked down one column. */
class Page(private val activity: Activity) {
    private val column = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(12), dp(24), dp(28))
    }
    val view = ScrollView(activity).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(
            // On a tablet or a phone on its side, the column stays a readable width.
            LinearLayout(activity).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(column, LinearLayout.LayoutParams(minOf(dp(520), activity.resources.displayMetrics.widthPixels), MATCH_PARENT))
            },
        )
    }

    enum class Look { MAIN, SOFT, PLAIN }

    fun clear() = column.removeAllViews()

    fun add(view: View, top: Int = 0, height: Int = WRAP_CONTENT) =
        column.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, height).apply { topMargin = dp(top) })

    /** Takes up spare height, so what follows sits lower on a tall screen. */
    fun space(weight: Float = 1f) = column.addView(View(activity), LinearLayout.LayoutParams(MATCH_PARENT, 0, weight))

    /** The app's bell, on a screen with room for it. */
    fun picture() {
        if (activity.resources.configuration.screenHeightDp < 700) return
        val bell = ImageView(activity).apply { setImageResource(R.drawable.ic_launcher_foreground) }
        add(bell, 16, dp(190))
    }

    fun label(words: String, size: Float, color: Int = R.color.ink, font: Int = R.font.rubik) = TextView(activity).apply {
        text = words
        textSize = size
        typeface = font(font)
        setTextColor(activity.getColor(color))
        setLineSpacing(0f, 1.15f)
    }

    fun title(words: String, top: Int = 0) =
        label(words, 30f, font = R.font.rubik_semibold).also {
            it.setLineSpacing(0f, 1.05f)
            it.isAccessibilityHeading = true
            add(it, top)
        }

    fun section(words: String) =
        label(words, 20f, font = R.font.rubik_medium).also {
            it.isAccessibilityHeading = true
            add(it, 36)
        }

    fun text(words: String, top: Int = 8, color: Int = R.color.muted) = label(words, 16f, color).also { add(it, top) }

    /** One short line saying what is going on. It keeps its height while empty. */
    fun status() = label("", 24f, font = R.font.rubik_semibold).also {
        it.gravity = Gravity.CENTER
        it.minLines = 1
        add(it, 8)
    }

    /** The row at the top of a screen: words on the left, one icon button beside them. */
    fun bar(words: String, icon: Int, about: String, iconFirst: Boolean, action: () -> Unit) {
        val button = ImageButton(activity).apply {
            setImageResource(icon)
            imageTintList = tint(R.color.ink)
            background = RippleDrawable(tint(R.color.tint), null, shape(R.color.ink, 24))
            contentDescription = about
            setOnClickListener { action() }
        }
        val label = label(words, if (iconFirst) 24f else 18f, font = R.font.rubik_medium)
        if (iconFirst) label.isAccessibilityHeading = true
        val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val side = LinearLayout.LayoutParams(dp(48), dp(48))
        val rest = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        if (iconFirst) {
            row.addView(button, side.apply { marginStart = -dp(12) })
            row.addView(label, rest.apply { marginStart = dp(4) })
        } else {
            row.addView(label, rest)
            row.addView(button, side.apply { marginEnd = -dp(12) })
        }
        add(row)
    }

    fun button(words: String, look: Look = Look.SOFT, top: Int = 12, action: () -> Unit) =
        makeButton(words, look, action).also { add(it, top) }

    private fun makeButton(words: String, look: Look, action: () -> Unit) = Button(activity, null, 0, 0).apply {
        text = words
        textSize = 16f
        typeface = font(R.font.rubik_medium)
        gravity = Gravity.CENTER
        isAllCaps = false
        minHeight = dp(if (look == Look.PLAIN) 48 else 56)
        setPadding(dp(20), dp(8), dp(20), dp(8))
        setTextColor(activity.getColor(if (look == Look.MAIN) R.color.on_blue else R.color.blue))
        val fill = when (look) {
            Look.MAIN -> shape(R.color.blue, 28)
            Look.SOFT -> shape(R.color.tint, 28)
            Look.PLAIN -> null
        }
        background = RippleDrawable(ColorStateList.valueOf(activity.getColor(R.color.muted) and 0x55FFFFFF), fill, shape(R.color.ink, 28))
        setOnClickListener { action() }
    }

    /** A line with a name, a note under it, and either a button or a tick at its end. */
    fun row(name: String, note: String, button: String?, action: () -> Unit = {}) {
        val words = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(name, 16f, font = R.font.rubik_medium))
            addView(label(note, 14f, R.color.muted))
        }
        val row = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            addView(words, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(16) })
        }
        if (button != null) {
            row.addView(
                makeButton(button, Look.SOFT, action).apply {
                    minHeight = dp(48)
                    contentDescription = "$button: $name"
                },
            )
        } else {
            row.addView(
                ImageView(activity).apply {
                    setImageResource(R.drawable.ic_check)
                    imageTintList = tint(R.color.blue)
                    contentDescription = "On"
                },
                LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(12) },
            )
        }
        add(row, 8)
    }

    /** Something that needs doing, set apart from the rest of the page. */
    fun notice(words: String, note: String?, button: String?, top: Int = 12, action: () -> Unit = {}) {
        val inside = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(R.color.surface, 20)
            setPadding(dp(20), dp(16), dp(20), dp(if (button == null) 16 else 8))
            addView(label(words, 16f, font = R.font.rubik_medium))
            if (note != null) addView(label(note, 14f, R.color.muted))
            if (button != null) {
                addView(
                    makeButton(button, Look.PLAIN, action).apply { setPadding(0, 0, dp(12), 0) },
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
                )
            }
        }
        add(inside, top)
    }

    fun field(name: String, value: String, type: Int, top: Int = 24): EditText {
        val label = label(name, 14f, R.color.muted, R.font.rubik_medium)
        val field = EditText(activity).apply {
            id = View.generateViewId()
            setText(value)
            textSize = 18f
            typeface = font(R.font.rubik)
            setTextColor(activity.getColor(R.color.ink))
            background = shape(R.color.surface, 16).apply { setStroke(dp(1), activity.getColor(R.color.muted)) }
            setPadding(dp(16), dp(14), dp(16), dp(14))
            inputType = InputType.TYPE_CLASS_TEXT or type
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        label.labelFor = field.id
        add(label, top)
        add(field, 6)
        return field
    }

    /** The link code, in the two halves people read out. */
    fun code(code: String) {
        val row = LinearLayout(activity).apply {
            gravity = Gravity.CENTER
            contentDescription = code.toList().joinToString(" ")
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        for (half in code.chunked(4)) {
            row.addView(
                label(half, 34f, R.color.bell_ink, R.font.rubik_semibold).apply {
                    gravity = Gravity.CENTER
                    letterSpacing = 0.12f
                    maxLines = 1
                    setAutoSizeTextTypeUniformWithConfiguration(18, 34, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                    background = shape(R.color.bell, 20)
                    setPadding(dp(8), dp(12), dp(4), dp(12))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(0, dp(84), 1f).apply {
                    marginStart = dp(6)
                    marginEnd = dp(6)
                },
            )
        }
        add(row, 32)
    }

    fun tint(color: Int): ColorStateList = ColorStateList.valueOf(activity.getColor(color))

    fun dp(n: Int) = (n * activity.resources.displayMetrics.density).toInt()

    private fun font(id: Int): Typeface = activity.resources.getFont(id)

    private fun shape(color: Int, round: Int) = GradientDrawable().apply {
        setColor(activity.getColor(color))
        cornerRadius = dp(round).toFloat()
    }
}
