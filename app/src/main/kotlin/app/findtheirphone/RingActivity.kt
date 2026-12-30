package app.findtheirphone

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/** Covers the screen, also when locked, with one big Stop button. */
class RingActivity : Activity() {
    private val close: () -> Unit = { finishAndRemoveTask() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val dp = resources.displayMetrics.density
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding((24 * dp).toInt(), (24 * dp).toInt(), (24 * dp).toInt(), (24 * dp).toInt())
                addView(
                    TextView(context).apply {
                        text = RingService.title()
                        textSize = 32f
                        typeface = resources.getFont(R.font.rubik_semibold)
                        gravity = Gravity.CENTER
                        setTextColor(getColor(android.R.color.white))
                    },
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
                )
                addView(
                    RingDisc(context).apply {
                        mode = RingDisc.Mode.RINGING
                        setOnClickListener { RingService.stop() }
                    },
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = (40 * dp).toInt() },
                )
            },
        )
    }

    override fun onStart() {
        super.onStart()
        RingService.onEnd = close
        if (!RingService.ringing) close()
    }

    override fun onStop() {
        if (RingService.onEnd === close) RingService.onEnd = null
        super.onStop()
    }
}
