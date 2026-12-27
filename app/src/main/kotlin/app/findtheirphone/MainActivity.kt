package app.findtheirphone

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Checks what the alarm needs on this phone, and rings it as a test. */
class MainActivity : Activity() {
    private lateinit var page: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!RingService.ringing) SoundOverride(this).restoreVolume()
        val pad = (20 * resources.displayMetrics.density).toInt()
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply { addView(page) })
    }

    // Drawn again each time, because the person may be back from a settings screen.
    override fun onResume() {
        super.onResume()
        draw()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) = draw()

    @SuppressLint("BatteryLife")
    private fun draw() {
        page.removeAllViews()
        val notifications = getSystemService(NotificationManager::class.java)
        val app = Uri.parse("package:$packageName")

        text("Alarm test", 24f)
        text("This version only rings the phone it's on. ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}.")

        text("1. Turn these on", 20f)
        need("Notifications", notifications.areNotificationsEnabled()) {
            if (Build.VERSION.SDK_INT >= 33 && shouldAskForNotifications()) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            } else {
                open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
        }
        need("Ring through Do Not Disturb", notifications.isNotificationPolicyAccessGranted) {
            open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
        need("Keep working when the phone sleeps", getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app))
        }
        if (Build.VERSION.SDK_INT >= 34) {
            need("Show the Stop screen when locked", notifications.canUseFullScreenIntent()) {
                open(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, app))
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            need("Set exact alarms", AlarmReceiver.allowed(this)) {
                open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app))
            }
        }

        text("2. Try it", 20f)
        text("Pick a time, then lock the phone and put it on silent. It's loud, and it stops by itself after 2 minutes.")
        button("Ring in 10 seconds") { ringIn(10, "10 seconds") }
        button("Ring in 30 minutes") { ringIn(30 * 60, "30 minutes") }
        button("Ring now") { RingService.start(this) }
        button("Stop") { RingService.stop(this) }

        LastRing.read(this)?.let {
            text("Last ring", 20f)
            text(it)
        }
    }

    private fun shouldAskForNotifications(): Boolean {
        val prefs = getSharedPreferences("asked", MODE_PRIVATE)
        val first = !prefs.getBoolean("notifications", false)
        prefs.edit().putBoolean("notifications", true).apply()
        return first
    }

    private fun ringIn(seconds: Int, words: String) {
        if (!AlarmReceiver.allowed(this)) return toast("Turn on exact alarms first.")
        AlarmReceiver.ringIn(this, seconds)
        toast("Ringing in $words. Lock the phone now.")
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: Exception) {
            toast("This phone has no such screen. Look for this app in Settings.")
        }
    }

    private fun toast(words: String) = Toast.makeText(this, words, Toast.LENGTH_LONG).show()

    private fun need(name: String, on: Boolean, fix: () -> Unit) {
        if (on) text("✓ $name") else button("Turn on: $name", fix)
    }

    private fun text(words: String, size: Float = 16f) = add(TextView(this).apply {
        text = words
        textSize = size
    })

    private fun button(words: String, action: () -> Unit) = add(Button(this).apply {
        text = words
        isAllCaps = false
        setOnClickListener { action() }
    })

    private fun add(view: View) = page.addView(
        view,
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = (10 * resources.displayMetrics.density).toInt() },
    )
}
