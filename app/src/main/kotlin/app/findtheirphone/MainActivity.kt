package app.findtheirphone

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.text.format.DateUtils
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/** Links the two phones, rings the other one, and checks what a ring needs on this one. */
class MainActivity : Activity() {
    private lateinit var page: LinearLayout
    private lateinit var status: TextView
    private lateinit var version: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val settings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private var code: String? = null
    private var state = LinkState.NONE
    private var busy = false
    private var visible = false
    private var ringUntil = 0L
    private var update: Update? = null
    private var checking = false
    private var newest = false
    private var askedToUpdate = false
    private var inSettings = false
    private var partnerBeforeCode: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!RingService.ringing) SoundOverride(this).restoreVolume()
        val pad = dp(20)
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply { addView(page) })
    }

    // Drawn again each time, because the person may be back from a settings screen.
    override fun onResume() {
        super.onResume()
        visible = true
        inSettings = false
        onScreen = this
        state = Server.known(this)
        draw()
        refresh()
        checkForUpdate()
    }

    override fun onPause() {
        visible = false
        onScreen = null
        handler.removeCallbacksAndMessages(null)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        // Leaving the app is the quiet moment to replace it.
        val ready = update ?: return
        if (Updater.canBeSilent && !settings.getBoolean("ask_to_update", false) && !isChangingConfigurations && !inSettings) install(ready)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) = draw()

    private fun draw() {
        page.removeAllViews()
        update?.let { drawUpdate(it) }
        when {
            !App.connected -> text("This build isn't connected to a server, so it can only ring this phone.")
            state.partner != null && Server.linked(this) && code == null -> drawRing(state.partner!!)
            else -> drawLink()
        }
        drawSetup()
        drawSound()
        drawTest()
        if (state.partner != null && Server.linked(this) && code == null) drawManage(state.partner!!)
    }

    // Updating

    private fun checkForUpdate() {
        if (checking || update != null || !Updater.allowed(this)) return offerUpdate()
        checking = true
        App.background {
            val answer = runCatching { Updater.download(this) }
            val found = answer.getOrNull()
            App.onMain {
                checking = false
                update = found
                newest = answer.isSuccess && found == null
                if (visible && newest && ::version.isInitialized) version.text = versionText()
                if (visible && found != null) {
                    draw()
                    offerUpdate()
                }
            }
        }
    }

    /** Where Android insists on asking, asks once each time the app is opened. */
    private fun offerUpdate() {
        val ready = update ?: return
        if (askedToUpdate || (Updater.canBeSilent && !settings.getBoolean("ask_to_update", false))) return
        askedToUpdate = true
        settings.edit().remove("ask_to_update").apply()
        install(ready)
    }

    /** Never during a ring or while linking: Android closes the app to replace it. */
    private fun install(ready: Update) {
        if (RingService.ringing || code != null || busy || System.currentTimeMillis() < ringUntil) return
        Updater.setProblem(this, null)
        if (!Updater.canBeSilent) {
            runCatching { Updater.openInstaller(this, ready) }.onFailure {
                Updater.setProblem(this, it.message ?: it.javaClass.simpleName)
                showUpdateProblem()
            }
            return
        }
        App.background {
            runCatching { Updater.install(applicationContext, ready) }.onFailure {
                Updater.setProblem(applicationContext, it.message ?: it.javaClass.simpleName)
                App.onMain { showUpdateProblem() }
            }
        }
    }

    private fun drawUpdate(ready: Update) {
        text("Version 0.${ready.build} is ready", 18f)
        if (ready.notes.isNotEmpty()) text(ready.notes)
        if (Updater.canBeSilent) text("It installs by itself when you leave the app.")
        button("Update now") { install(ready) }
        val problem = Updater.problem(this) ?: return
        text("The last try didn't install. Android said: $problem")
        button("Download it in the browser instead") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${Updater.url}/FindPartnersPhone.apk")))
        }
    }

    fun showUpdateProblem() {
        if (visible) draw()
    }

    // Ringing the other phone

    private fun drawRing(partner: String) {
        text(partner, 28f)
        if (state.partnerSeen > 0) {
            text("Last checked in ${DateUtils.getRelativeTimeSpanString(state.partnerSeen, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}")
        }
        drawVolume()
        button("Ring") { ring(volume()) }.apply {
            textSize = 28f
            minHeight = dp(96)
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.ring_red))
            setTextColor(Color.WHITE)
        }
        button("Phone lost? Ring at full volume") { ring(100) }
        button("Stop ringing") { ask({ Server.stop(this) }) { show(it) } }
        status = text("", 18f)
        showStatus()
    }

    private fun volume() = settings.getInt("chosen_volume", DEFAULT_VOLUME)

    private fun drawVolume() {
        val label = text("Volume: ${volume()}%", 18f)
        add(SeekBar(this).apply {
            max = VOLUMES.lastIndex
            progress = VOLUMES.indexOfLast { it <= volume() }
            contentDescription = "Volume"
            setPadding(paddingLeft, dp(12), paddingRight, dp(12))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, byPerson: Boolean) {
                    settings.edit().putInt("chosen_volume", VOLUMES[value]).apply()
                    label.text = "Volume: ${VOLUMES[value]}%"
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        })
    }

    private fun ring(volume: Int) = ask({ Server.ring(this, volume) }) {
        ringUntil = System.currentTimeMillis() + RingService.MAX_RING_MS + 35_000
        show(it)
        refreshIn(1_000)
    }

    private fun showStatus() {
        val name = state.partner ?: return
        if (ringUntil == 0L) return // An old ring, from before the app was opened.
        status.text = when (state.ringStatus) {
            "sent" -> "Sent. Waiting for $name's phone…"
            "ringing" -> "$name's phone is ringing."
            "stopped" -> "The ring was stopped."
            "ended" -> "It rang for 2 minutes and nobody stopped it."
            "unreachable" -> "Couldn't reach $name's phone. It may be off or have no internet."
            "gone" -> "The app was removed from $name's phone."
            "failed" -> "The ring didn't work. Try again."
            else -> ""
        }
    }

    // Keeping up with the server

    private fun show(new: LinkState) {
        val old = state
        state = new
        // While a code is showing, wait for a phone other than the one linked before.
        val linked = code != null && new.partnerId != null && new.partnerId != partnerBeforeCode
        if (linked) code = null
        if (linked || (code == null && new.partner != old.partner)) draw() else if (::status.isInitialized) showStatus()
    }

    private fun refreshIn(ms: Long) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ refresh() }, ms)
    }

    private fun refresh() {
        if (!App.connected || !Server.linked(this)) return
        App.background {
            val answer = try {
                Server.state(this)
            } catch (e: Exception) {
                if ((e as? ServerProblem)?.status == 401) LinkState.NONE else null
            }
            App.onMain {
                if (!visible) return@onMain
                answer?.let { show(it) }
                val ringing = state.ringStatus in listOf("sent", "ringing") && System.currentTimeMillis() < ringUntil
                if (code != null) refreshIn(2_000) else if (ringing) refreshIn(1_000)
            }
        }
    }

    /** Runs [work] off the main thread, then [done] with its answer, or shows what went wrong. */
    private fun <T> ask(work: () -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true
        App.background {
            val result = runCatching(work)
            App.onMain {
                busy = false
                if (!visible) return@onMain
                result.onSuccess(done).onFailure {
                    toast((it as? ServerProblem)?.message ?: "Couldn't connect. Check this phone's internet and try again.")
                    if (it is ServerProblem && it.status == 401) {
                        state = LinkState.NONE
                        draw()
                    }
                }
            }
        }
    }

    // Linking

    private fun drawLink() {
        text("Link your two phones", 24f)
        val shown = code
        if (shown != null) {
            text("Open this app on the other phone and type this code. It works once, for 10 minutes.")
            text("${shown.take(4)}-${shown.drop(4)}", 40f)
            button("Cancel") { cancelCode() }
            return
        }
        val name = field("Your name, as the other phone will show it", settings.getString("name", "")!!, InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        fun withName(work: (String) -> Unit) {
            val n = name.text.toString().trim()
            if (n.isEmpty()) return toast("Type your name first.")
            settings.edit().putString("name", n).apply()
            work(n)
        }
        button("Show a code") {
            withName { n -> ask({ Server.link(this, n, PushService.token()) }) { showCode(it) } }
        }
        text("Or, if the other phone is showing a code:")
        val typed = field("Code", "", InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        button("Link with this code") {
            withName { n -> ask({ Server.join(this, n, PushService.token(), typed.text.toString()) }) { show(it) } }
        }
    }

    private fun showCode(new: String) {
        code = new
        partnerBeforeCode = state.partnerId
        draw()
        refreshIn(2_000)
    }

    private fun cancelCode() {
        code = null
        if (state.partner != null) return draw()
        ask({ Server.unlink(this) }) { draw() }
    }

    private fun drawManage(partner: String) {
        text("Linked phones", 20f)
        button("Link a new phone instead of $partner's") { ask({ Server.newCode(this) }) { showCode(it) } }
        button("Unlink") {
            AlertDialog.Builder(this)
                .setMessage("Unlink from $partner's phone? Neither phone can ring the other until you link them again.")
                .setPositiveButton("Unlink") { _, _ ->
                    ask({ Server.unlink(this) }) {
                        state = LinkState.NONE
                        draw()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    // This phone

    @SuppressLint("BatteryLife")
    private fun drawSetup() {
        val notifications = getSystemService(NotificationManager::class.java)
        val app = Uri.parse("package:$packageName")
        val before = page.childCount

        need("Notifications", notifications.areNotificationsEnabled()) {
            if (Build.VERSION.SDK_INT >= 33 && firstTime("notifications")) {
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
        need("Install its own updates", Updater.allowed(this)) {
            open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, app))
        }
        val ready = page.childCount == before
        page.addView(label(if (ready) "This phone is all set" else "Finish setting up this phone", 20f), before, spaced())
        if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            text("On a Samsung, also open Settings, search for \"sleeping apps\", and make sure this app isn't on that list.")
        }
    }

    // The sound

    private fun drawSound() {
        val picked = RingSound.name(this)
        text("Ring sound", 20f)
        text("When this phone is rung, it plays ${picked ?: "the chime"}.")
        button("Choose a sound file") {
            val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
            try {
                startActivityForResult(pick, PICK_SOUND)
                inSettings = true
            } catch (_: ActivityNotFoundException) {
                toast("This phone has no app for choosing files.")
            }
        }
        if (picked != null) button("Use the chime") {
            RingSound.useChime(this)
            draw()
        }
    }

    @Deprecated("Replaced by a library this app doesn't use")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val sound = data?.data
        if (request != PICK_SOUND || result != RESULT_OK || sound == null) return
        App.background {
            val saved = runCatching { RingSound.pick(this, sound) }
            App.onMain {
                toast(if (saved.isSuccess) "Saved. Test it below." else "That file didn't work. Pick a sound file under 20 MB.")
                if (visible) draw()
            }
        }
    }

    private fun drawTest() {
        text("Test this phone", 20f)
        if (state.partner == null || code != null) drawVolume()
        button("Ring this phone in 10 seconds") {
            if (!AlarmReceiver.allowed(this)) {
                toast("Turn on exact alarms first.")
            } else {
                AlarmReceiver.ringIn(this, 10, volume())
                toast("Ringing in 10 seconds. Lock the phone now.")
            }
        }
        if (RingService.ringing) button("Stop this phone's ring") { RingService.stop() }
        LastRing.read(this)?.let { text("Last ring here: $it") }
        version = text(versionText(), 14f)
    }

    private fun versionText() = "Version ${BuildConfig.VERSION_NAME}" + if (newest) ", the newest" else ""

    private fun firstTime(what: String): Boolean {
        val first = !settings.getBoolean("asked_$what", false)
        settings.edit().putBoolean("asked_$what", true).apply()
        return first
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
            inSettings = true
        } catch (_: Exception) {
            toast("This phone has no such screen. Look for this app in Settings.")
        }
    }

    // Building the page

    private fun toast(words: String) = Toast.makeText(this, words, Toast.LENGTH_LONG).show()

    private fun need(name: String, on: Boolean, fix: () -> Unit) {
        if (!on) button("Turn on: $name", fix)
    }

    private fun label(words: String, size: Float) = TextView(this).apply {
        if (size >= 18f) setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Large)
        text = words
        textSize = size
    }

    private fun text(words: String, size: Float = 16f) = label(words, size).also { add(it) }

    private fun button(words: String, action: () -> Unit) = Button(this).apply {
        text = words
        isAllCaps = false
        setOnClickListener { action() }
    }.also { add(it) }

    private fun field(words: String, value: String, type: Int) = EditText(this).apply {
        hint = words
        setText(value)
        inputType = InputType.TYPE_CLASS_TEXT or type
        imeOptions = EditorInfo.IME_ACTION_DONE
    }.also { add(it) }

    private fun add(view: View) = page.addView(view, spaced())

    private fun spaced() =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(10) }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    companion object {
        private const val DEFAULT_VOLUME = 5
        private const val PICK_SOUND = 7

        /** Finer at the quiet end, where a small change is easy to hear. */
        private val VOLUMES = listOf(1, 2, 3, 5, 7, 10, 15, 20, 30, 40, 50, 60, 70, 80, 90, 100)

        /** The app's screen while it is showing, or null. */
        var onScreen: MainActivity? = null
            private set
    }
}
