package app.findtheirphone

import android.animation.ValueAnimator
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A ring must go out at once, whatever else the app is doing, and get through a bad connection. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RingSpeedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val asked = CopyOnWriteArrayList<String>()
    private val held = CopyOnWriteArrayList<Socket>()

    @Volatile
    private var ringsToDrop = 0

    @Volatile
    private var ring = "stopped"
    private val server = site { socket ->
        val from = socket.getInputStream().bufferedReader()
        val path = from.readLine().split(" ")[1]
        var length = 0
        while (true) {
            val line = from.readLine()
            if (line.isEmpty()) break
            if (line.startsWith("content-length", ignoreCase = true)) length = line.substringAfter(":").trim().toInt()
        }
        repeat(length) { from.read() }
        asked += path
        if (path == "/ring" && ringsToDrop-- > 0) return@site socket.close()
        if (path == "/ring") ring = "sent"
        if (path == "/stop") ring = "stopped"
        val body = """{"partner":{"id":"p","name":"Sam","seen":1},"ring":{"id":"r","status":"$ring","took":48}}"""
        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
        socket.close()
    }

    @Volatile
    private var over = false

    // One that is only accepted while the test ends must be closed too, or the next test's update check waits behind it.
    private val stuck = site {
        held += it
        if (over) it.close()
    }

    private fun site(answer: (Socket) -> Unit) = ServerSocket(0).also { site ->
        thread(isDaemon = true) {
            while (true) {
                val socket = try { site.accept() } catch (_: IOException) { return@thread }
                runCatching { answer(socket) }
            }
        }
    }

    @Before
    fun setUp() {
        App.connected = true
        // An endless animation would keep the test's main thread busy for good.
        ValueAnimator::class.java.getMethod("setDurationScale", Float::class.java).invoke(null, 0f)
        Server.url = "http://127.0.0.1:${server.localPort}"
        Updater.url = "http://127.0.0.1:${stuck.localPort}"
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        context.getSharedPreferences("link", Context.MODE_PRIVATE).edit()
            .putString("auth", "x").putString("partner", "Sam").putString("partner_id", "p").commit()
    }

    @After
    fun tearDown() {
        App.connected = false
        over = true
        stuck.close()
        held.forEach { it.close() }
        server.close()
    }

    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private fun waitFor(what: String, seconds: Int, check: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!check()) {
            assertTrue("Too slow: $what. Asked: $asked. Shown: ${shown()}", System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
            Thread.sleep(20)
        }
    }

    private var app: MainActivity? = null
    private fun shown() = app?.let { words(it) }
    private fun open(): MainActivity = Robolectric.buildActivity(MainActivity::class.java).setup().get().also { app = it }
    private fun disc(a: MainActivity) = all(a.window.decorView).filterIsInstance<RingDisc>().single()
    private fun words(a: MainActivity) = all(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }

    private fun tap(a: MainActivity, words: String) = all(a.window.decorView).first { it is TextView && it.text.toString() == words }.performClick()
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    private fun tapRing(a: MainActivity) {
        disc(a).performClick()
        pass(600)
        tap(a, "Ring now")
    }

    private fun touch(v: View, action: Int) {
        v.layout(0, 0, 600, 600)
        val now = SystemClock.uptimeMillis()
        v.dispatchTouchEvent(MotionEvent.obtain(now, now, action, 300f, 300f, 0))
    }

    @Test
    fun aQuickDoubleTapDoesNotRing() {
        val app = open()
        disc(app).performClick()
        tap(app, "Ring now")
        pass(1_000)
        Thread.sleep(300)
        assertFalse("/ring" in asked)
        tap(app, "Cancel")
        assertEquals("Ring", disc(app).contentDescription)
    }

    @Test
    fun fullVolumeOnlyRingsAfterALongPress() {
        val app = open()
        tap(app, "Lost phone? Ring at full volume")
        pass(600)
        // Let go at once: letting time pass here would run the whole press.
        touch(disc(app), MotionEvent.ACTION_DOWN)
        touch(disc(app), MotionEvent.ACTION_UP)
        pass(3_000)
        Thread.sleep(300)
        assertFalse("/ring" in asked)
        touch(disc(app), MotionEvent.ACTION_DOWN)
        pass(1_700)
        waitFor("the ring", 8) { "/ring" in asked }
    }

    @Test
    fun leavingTheAppForgetsTheQuestion() {
        val app = Robolectric.buildActivity(MainActivity::class.java).setup()
        tap(app.get(), "Lost phone? Ring at full volume")
        app.pause().resume()
        assertEquals("Ring", disc(app.get()).contentDescription)
    }

    @Test
    fun aStuckUpdateCheckDoesNotHoldUpARing() {
        val app = open()
        waitFor("the update check to start", 10) { held.isNotEmpty() }
        tapRing(app)
        waitFor("the ring", 8) { "/ring" in asked }
        waitFor("the answer", 8) { "Not ringing yet" in words(app) }
        assertEquals("Cancel", disc(app).contentDescription)
        ring = "ringing"
        waitFor("the ringing to show", 5) { "Ringing now" in words(app) }
        assertTrue("Sam's phone is making sound. It took 48 seconds to answer." in words(app))
        assertEquals("Stop", disc(app).contentDescription)
    }

    @Test
    fun triesAgainWhenTheConnectionDrops() {
        // Android may repeat a dropped request itself, so drop more than one.
        ringsToDrop = 4
        val app = open()
        tapRing(app)
        waitFor("a note that it is trying again", 5) { "This phone's connection is bad. Still trying." in words(app) }
        waitFor("the ring to get through", 12) { "Not ringing yet" in words(app) }
    }

    @Test
    fun stopWorksWhileARingIsStillTrying() {
        ringsToDrop = 1_000
        val app = open()
        tapRing(app)
        waitFor("a second try", 8) { asked.count { it == "/ring" } >= 2 }
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        disc(app).performClick()
        assertEquals("Ring", disc(app).contentDescription)
        waitFor("the stop", 8) { "/stop" in asked }
        val rings = asked.count { it == "/ring" }
        Thread.sleep(1_500)
        assertEquals(rings, asked.count { it == "/ring" })
    }
}
