package app.findtheirphone

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/** Links the two phones, rings the other one, and checks what a ring needs on this one. */
class MainActivity : Activity() {
    private lateinit var page: Page
    private var disc: RingDisc? = null
    private var status: TextView? = null
    private var detail: TextView? = null
    private var version: TextView? = null
    private var nameField: EditText? = null
    private var codeField: EditText? = null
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
    private var showingSettings = false
    private var typingCode = false

    /** The volume of a ring that still has to be confirmed. */
    private var asking: Int? = null
    private var askedAt = 0L
    private var sending = false
    private var retrying = false
    private var ringProblem: String? = null

    /** Whether the server's last answer got lost, so what the screen says may be old. */
    private var offline = false
    private var ringStarted = 0L

    /** Counts the rings sent from here, so an answer to one that was stopped meanwhile is known as old. */
    @Volatile
    private var attempt = 0

    /** Changes when something is asked of the server, so an older answer doesn't overwrite a newer one. */
    private var turn = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!RingService.ringing) SoundOverride(this).restoreVolume()
        page = Page(this)
        setContentView(page.view)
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
        // The app never opens again with a ring one tap away.
        asking = null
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

    @Deprecated("Replaced by a library this app doesn't use")
    override fun onBackPressed() {
        when {
            showingSettings -> go { showingSettings = false }
            asking != null -> go { asking = null }
            typingCode -> go { typingCode = false }
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    /** Changes to another screen, which starts at its top. */
    private fun go(change: () -> Unit) {
        change()
        draw()
        page.view.scrollTo(0, 0)
    }

    private val paired get() = state.partner != null && Server.linked(this) && code == null

    private fun draw() {
        page.clear()
        disc = null
        status = null
        detail = null
        version = null
        when {
            showingSettings -> drawSettings()
            App.connected && paired && asking != null -> drawAsk(state.partner!!, asking!!)
            App.connected && paired -> drawRing(state.partner!!)
            else -> drawLink()
        }
    }

    private fun drawTop(words: String) {
        page.bar(words, R.drawable.ic_settings, "Settings", iconFirst = false) { go { showingSettings = true } }
        update?.let { drawUpdate(it) }
        val missing = needs().count { !it.on && !it.optional }
        if (missing > 0 && (paired || !App.connected)) {
            val what = if (missing == 1) "1 setting needs" else "$missing settings need"
            page.notice("This phone may not ring yet", "$what to be turned on.", "Finish setup") { go { showingSettings = true } }
        }
    }

    private fun drawSettings() {
        page.bar("Settings", R.drawable.ic_back, "Back", iconFirst = true) { go { showingSettings = false } }
        update?.let { drawUpdate(it) }
        drawSetup()
        drawSound()
        drawTest()
        if (paired) drawManage(state.partner!!)
        version = page.label(versionText(), 14f, R.color.muted).also { page.add(it, 40) }
    }

    // Updating

    private fun checkForUpdate() {
        if (checking || update != null || !Updater.allowed(this)) return offerUpdate()
        checking = true
        App.slow {
            val answer = runCatching { Updater.download(this) }
            val found = answer.getOrNull()
            App.onMain {
                checking = false
                update = found
                newest = answer.isSuccess && found == null
                if (visible && newest) version?.text = versionText()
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
        App.slow {
            runCatching { Updater.install(applicationContext, ready) }.onFailure {
                Updater.setProblem(applicationContext, it.message ?: it.javaClass.simpleName)
                App.onMain { showUpdateProblem() }
            }
        }
    }

    private fun drawUpdate(ready: Update) {
        val notes = listOf(ready.notes, if (Updater.canBeSilent) "It installs when you leave the app." else "")
        page.notice("Version 0.${ready.build} is ready", notes.filter { it.isNotEmpty() }.joinToString("\n"), "Update now") { install(ready) }
        val problem = Updater.problem(this) ?: return
        page.notice("The update didn't install", "Android said: $problem", "Download it in the browser") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${Updater.url}/FindPartnersPhone.apk")))
        }
    }

    fun showUpdateProblem() {
        if (visible) draw()
    }

    // Ringing the other phone

    private fun drawRing(partner: String) {
        drawTop(getString(R.string.app_name))
        page.title("$partner's phone", 20)
        if (state.partnerSeen > 0) {
            val now = System.currentTimeMillis()
            val ago = if (now - state.partnerSeen < DateUtils.MINUTE_IN_MILLIS) {
                "just now"
            } else {
                DateUtils.getRelativeTimeSpanString(state.partnerSeen, now, DateUtils.MINUTE_IN_MILLIS)
            }
            page.text("Last online $ago", 4)
        }
        page.space()
        disc = RingDisc(this).also {
            it.setOnClickListener { _ ->
                when {
                    it.mode == RingDisc.Mode.IDLE -> askToRing(volume())
                    // A quick second tap on Ring isn't meant to cancel it.
                    SystemClock.elapsedRealtime() - ringStarted > 800 -> stopRinging()
                }
            }
            page.add(it, 16)
        }
        status = page.status().apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        detail = page.text("", 4).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            minLines = 2
        }
        page.space()
        drawVolume()
        page.button("Lost phone? Ring at full volume", top = 16) { askToRing(100) }
        showStatus()
    }

    private fun askToRing(volume: Int) {
        askedAt = SystemClock.elapsedRealtime()
        go { asking = volume }
    }

    /** Shown before every ring, so a stray tap can't set the other phone off. A loud ring takes a long press. */
    private fun drawAsk(partner: String, volume: Int) {
        fun send() {
            // A quick double tap on the button before this screen isn't a yes.
            if (SystemClock.elapsedRealtime() - askedAt < 500) return
            go { asking = null }
            ring(volume)
        }
        page.bar("Back", R.drawable.ic_back, "Back", iconFirst = true) { go { asking = null } }
        page.title(if (volume == 100) "Ring $partner's phone at full volume?" else "Ring $partner's phone?", 20)
        if (volume >= LOUD) {
            page.text(if (volume == 100) "It will be as loud as it can, even on silent." else "It will ring at $volume%, even on silent. That's loud.")
            page.space()
            page.add(
                RingDisc(this).apply {
                    mode = RingDisc.Mode.HOLD
                    onHeld = { send() }
                    // Only a screen reader or a keyboard gets here. A finger has to hold.
                    setOnClickListener { send() }
                },
                16,
            )
            page.status().text = "Hold to ring"
            page.space()
        } else {
            page.text("It will chime at $volume%, even on silent.")
            page.space()
            page.button("Ring now", Page.Look.MAIN, 24) { send() }
        }
        page.button("Cancel") { go { asking = null } }
    }

    private fun stopRinging() {
        if (!sending) return ask({ Server.stop(this) }) { show(it) }
        attempt++
        turn++
        sending = false
        ringUntil = 0
        showStatus()
    }

    private fun volume() = settings.getInt("chosen_volume", DEFAULT_VOLUME)

    private fun drawVolume() {
        val value = page.label("${volume()}%", 16f, font = R.font.rubik_medium)
        page.add(
            LinearLayout(this).apply {
                addView(page.label("Volume", 16f, font = R.font.rubik_medium), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(value)
            },
            8,
        )
        page.add(
            SeekBar(this).apply {
                max = VOLUMES.lastIndex
                progress = VOLUMES.indexOfLast { it <= volume() }
                contentDescription = "Volume"
                progressTintList = page.tint(R.color.blue)
                progressBackgroundTintList = page.tint(R.color.muted)
                thumbTintList = page.tint(R.color.blue)
                splitTrack = false
                setPadding(page.dp(8), 0, page.dp(8), 0)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, step: Int, byPerson: Boolean) {
                        settings.edit().putInt("chosen_volume", VOLUMES[step]).apply()
                        value.text = "${VOLUMES[step]}%"
                    }

                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = Unit
                })
            },
            height = page.dp(48),
        )
    }

    private fun ring(volume: Int) {
        if (busy || sending) return
        val mine = ++attempt
        turn++
        sending = true
        retrying = false
        ringProblem = null
        offline = false
        ringStarted = SystemClock.elapsedRealtime()
        showStatus()
        App.urgent {
            val result = runCatching {
                Server.ringPatiently(this, volume, cancelled = { attempt != mine }) {
                    App.onMain {
                        if (attempt == mine) {
                            retrying = true
                            showStatus()
                        }
                    }
                }
            }
            // Stopped while it was on its way. A failed try may still have got through.
            if (attempt != mine) runCatching { Server.stop(this) }
            App.onMain { if (attempt == mine) rang(result) }
        }
    }

    private fun rang(result: Result<LinkState>) {
        sending = false
        turn++
        result.onSuccess {
            ringUntil = System.currentTimeMillis() + RingService.MAX_RING_MS + 35_000
            state = it
            if (visible) refreshIn(1_000)
        }.onFailure {
            ringProblem = (it as? ServerProblem)?.message ?: "Couldn't connect. Check this phone's internet and try again."
            if (it is ServerProblem && it.status == 401) {
                state = LinkState.NONE
                if (visible) draw()
            }
        }
        showStatus()
    }

    /** Says how far the ring got: still leaving this phone, waiting for the other one, or ringing there. */
    private fun showStatus() {
        val name = state.partner ?: return
        val active = System.currentTimeMillis() < ringUntil
        val slow = SystemClock.elapsedRealtime() - ringStarted > 8_000
        var mode = RingDisc.Mode.IDLE
        val (title, more) = when {
            sending -> {
                mode = RingDisc.Mode.CALLING
                "Sending…" to if (retrying) "This phone's connection is bad. Still trying." else ""
            }
            ringProblem != null -> "Not sent" to ringProblem!!
            ringUntil == 0L -> "" to "" // An old ring, from before the app was opened.
            state.ringStatus == "sent" && active -> {
                mode = RingDisc.Mode.CALLING
                "Not ringing yet" to when {
                    offline -> OFFLINE
                    slow -> "$name's phone may be asleep. Still calling it, so there's no need to tap again."
                    else -> "Sent. Waiting for $name's phone to answer."
                }
            }
            state.ringStatus == "ringing" && active -> {
                mode = RingDisc.Mode.RINGING
                "Ringing now" to when {
                    offline -> OFFLINE
                    state.ringTook >= 10 -> "$name's phone is making sound. It took ${state.ringTook} seconds to answer."
                    else -> "$name's phone is making sound."
                }
            }
            else -> when (state.ringStatus) {
                "ringing", "ended" -> "It rang for 2 minutes" to "Nobody stopped it."
                "stopped" -> "Stopped" to ""
                "sent", "unreachable" -> "No answer" to "$name's phone didn't ring. It may be off or have no internet."
                "gone" -> "Can't ring" to "The app was removed from $name's phone."
                "failed" -> "It didn't ring" to "Something went wrong. Try again."
                else -> "" to ""
            }
        }
        disc?.mode = mode
        // Setting the same words again would make a screen reader repeat them.
        if (status?.text?.toString() != title) status?.text = title
        if (detail?.text?.toString() != more) detail?.text = more
    }

    // Keeping up with the server

    private fun show(new: LinkState) {
        val old = state
        state = new
        // While a code is showing, wait for a phone other than the one linked before.
        val linked = code != null && new.partnerId != null && new.partnerId != partnerBeforeCode
        if (linked) code = null
        if (linked || (code == null && new.partner != old.partner)) go { typingCode = false } else showStatus()
    }

    private fun refreshIn(ms: Long) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ refresh() }, ms)
    }

    private fun refresh() {
        if (!App.connected || !Server.linked(this)) return
        val asked = turn
        App.background {
            val answer = try {
                Server.state(this)
            } catch (e: Exception) {
                if ((e as? ServerProblem)?.status == 401) LinkState.NONE else null
            }
            App.onMain {
                if (!visible) return@onMain
                if (turn == asked) {
                    offline = answer == null
                    answer?.let {
                        // It rings for its full time from when it starts, however late that is.
                        if (it.ringStatus == "ringing" && state.ringStatus == "sent") {
                            ringUntil = System.currentTimeMillis() + RingService.MAX_RING_MS + 35_000
                        }
                        show(it)
                    }
                }
                val ringing = state.ringStatus in listOf("sent", "ringing") && System.currentTimeMillis() < ringUntil
                showStatus()
                if (code != null) refreshIn(2_000) else if (ringing) refreshIn(1_000)
            }
        }
    }

    /** Runs [work] off the main thread, then [done] with its answer, or shows what went wrong. */
    private fun <T> ask(work: () -> T, failed: () -> Unit = {}, done: (T) -> Unit) {
        if (busy) return
        busy = true
        turn++
        App.urgent {
            val result = runCatching(work)
            App.onMain {
                busy = false
                turn++
                if (result.isFailure) failed()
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
        val name = nameField?.text?.toString() ?: settings.getString("name", "")!!
        val typed = codeField?.text?.toString().orEmpty()
        nameField = null
        codeField = null
        drawTop(getString(R.string.app_name))
        if (!App.connected) {
            page.title("Not connected", 20)
            page.text("This build isn't connected to a server, so it can only ring this phone.")
            return
        }
        val shown = code
        if (shown != null) {
            page.title("Type this code on the other phone", 20)
            page.text("Open this app there and choose \"Enter a code\". The code works once, for 10 minutes.")
            page.code(shown)
            page.text("Waiting for the other phone…", 24).gravity = Gravity.CENTER
            page.space()
            page.button("Cancel", Page.Look.PLAIN, 24) { cancelCode() }
            return
        }
        if (typingCode) {
            page.title("Enter the code", 20)
            page.text("It's on the other phone's screen.")
            val field = page.field("Code", typed, InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            field.letterSpacing = 0.1f
            codeField = field
            page.button("Link phones", Page.Look.MAIN, 24) {
                if (field.text.isBlank()) return@button toast("Type the code first.")
                ask({ Server.join(this, settings.getString("name", "")!!, PushService.token(), field.text.toString()) }) { show(it) }
            }
            page.button("Back", Page.Look.PLAIN) { go { typingCode = false } }
            return
        }
        page.title("Ring each other's phones, even on silent", 20)
        page.text("Install this app on both phones, then link them. One phone shows a code and the other enters it.")
        val field = page.field("Your name", name, InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        nameField = field
        page.text("The other phone shows this when you ring it.", 6).textSize = 14f
        fun withName(work: (String) -> Unit) {
            val n = field.text.toString().trim()
            if (n.isEmpty()) return toast("Type your name first.")
            settings.edit().putString("name", n).apply()
            work(n)
        }
        page.space()
        page.picture()
        page.space()
        page.button("Show a code", Page.Look.MAIN, 32) {
            withName { n -> ask({ Server.link(this, n, PushService.token()) }) { showCode(it) } }
        }
        page.button("Enter a code") { withName { go { typingCode = true } } }
    }

    private fun showCode(new: String) {
        code = new
        partnerBeforeCode = state.partnerId
        go { showingSettings = false }
        refreshIn(2_000)
    }

    private fun cancelCode() {
        code = null
        if (state.partner != null) return draw()
        ask({ Server.unlink(this) }) { draw() }
    }

    private fun drawManage(partner: String) {
        page.section("Linked phone")
        page.text("This phone is linked to $partner's.")
        page.button("Link a different phone") { ask({ Server.newCode(this) }) { showCode(it) } }
        page.button("Unlink", Page.Look.PLAIN, 4) {
            AlertDialog.Builder(this)
                .setMessage("Unlink from $partner's phone? Neither phone can ring the other until you link them again.")
                .setPositiveButton("Unlink") { _, _ ->
                    ask({ Server.unlink(this) }) {
                        state = LinkState.NONE
                        go { showingSettings = false }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    // This phone

    /** Something Android must allow. Without it a ring may not get through, unless it is [optional]. */
    private class Need(val name: String, val why: String, val on: Boolean, val optional: Boolean = false, val fix: () -> Unit)

    @SuppressLint("BatteryLife")
    private fun needs(): List<Need> {
        val notifications = getSystemService(NotificationManager::class.java)
        val app = Uri.parse("package:$packageName")
        return buildList {
            add(Need("Notifications", "Show who is ringing", notifications.areNotificationsEnabled()) {
                if (Build.VERSION.SDK_INT >= 33 && firstTime("notifications")) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                } else {
                    open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                }
            })
            add(Need("Do Not Disturb", "Ring even while it's on", notifications.isNotificationPolicyAccessGranted) {
                open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            })
            add(Need("Battery", "Keep working while the phone sleeps", getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
                open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app))
            })
            if (Build.VERSION.SDK_INT >= 34) {
                add(Need("Lock screen", "Show the Stop button while locked", notifications.canUseFullScreenIntent()) {
                    open(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, app))
                })
            }
            if (Build.VERSION.SDK_INT >= 31) {
                add(Need("Exact alarms", "Ring without delay", AlarmReceiver.allowed(this@MainActivity)) {
                    open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app))
                })
            }
            add(Need("App updates", "Install new versions of this app", Updater.allowed(this@MainActivity), optional = true) {
                open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, app))
            })
        }
    }

    private fun drawSetup() {
        page.section("This phone")
        page.text(if (needs().all { it.on || it.optional }) "This phone is ready to be rung." else "Turn these on so this phone can be rung.")
        for (need in needs()) page.row(need.name, need.why, if (need.on) null else "Turn on", need.fix)
        if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            page.notice("One more step on a Samsung", "Open Android's Settings, search for \"sleeping apps\", and make sure this app isn't on that list.", null)
        }
    }

    // The sound

    private fun drawSound() {
        val picked = RingSound.name(this)
        page.section("Ring sound")
        page.text("When this phone is rung, it plays ${picked ?: "the chime"}.")
        page.button("Choose a sound file") {
            val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
            try {
                startActivityForResult(pick, PICK_SOUND)
                inSettings = true
            } catch (_: ActivityNotFoundException) {
                toast("This phone has no app for choosing files.")
            }
        }
        if (picked != null) page.button("Use the chime", Page.Look.PLAIN, 4) {
            RingSound.useChime(this)
            draw()
        }
    }

    @Deprecated("Replaced by a library this app doesn't use")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val sound = data?.data
        if (request != PICK_SOUND || result != RESULT_OK || sound == null) return
        App.slow {
            val saved = runCatching { RingSound.pick(this, sound) }
            App.onMain {
                toast(if (saved.isSuccess) "Saved. Test it below." else "That file didn't work. Pick a sound file under 20 MB.")
                if (visible) draw()
            }
        }
    }

    private fun drawTest() {
        page.section("Test")
        page.text("Hear what this phone does when it's rung.")
        if (!paired) drawVolume()
        page.button("Ring this phone in 10 seconds") {
            if (!AlarmReceiver.allowed(this)) {
                toast("Turn on exact alarms first.")
            } else {
                AlarmReceiver.ringIn(this, 10, volume())
                toast("Ringing in 10 seconds. Lock the phone now.")
            }
        }
        if (RingService.ringing) page.button("Stop this phone's ring") { RingService.stop() }
        val last = LastRing.read(this) ?: return
        page.button("Details of the last ring", Page.Look.PLAIN, 4) {
            AlertDialog.Builder(this).setTitle("Last ring on this phone").setMessage(last).setPositiveButton("Close", null).show()
        }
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

    private fun toast(words: String) = Toast.makeText(this, words, Toast.LENGTH_LONG).show()

    companion object {
        private const val OFFLINE = "This phone lost its connection, so this may be out of date."
        private const val DEFAULT_VOLUME = 5

        /** From this volume on, a ring takes a long press. */
        private const val LOUD = 50
        private const val PICK_SOUND = 7

        /** Finer at the quiet end, where a small change is easy to hear. */
        private val VOLUMES = listOf(1, 2, 3, 5, 7, 10, 15, 20, 30, 40, 50, 60, 70, 80, 90, 100)

        /** The app's screen while it is showing, or null. */
        var onScreen: MainActivity? = null
            private set
    }
}
