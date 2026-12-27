package app.findtheirphone

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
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
                setPadding((32 * dp).toInt(), 0, (32 * dp).toInt(), 0)
                setBackgroundColor(getColor(R.color.ring_red))
                addView(TextView(context).apply {
                    text = "Your phone is being rung"
                    textSize = 28f
                    gravity = Gravity.CENTER
                    setTextColor(0xFFFFFFFF.toInt())
                })
                addView(
                    Button(context).apply {
                        text = "Stop"
                        textSize = 32f
                        setOnClickListener { RingService.stop(context) }
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (140 * dp).toInt())
                        .apply { topMargin = (48 * dp).toInt() },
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
