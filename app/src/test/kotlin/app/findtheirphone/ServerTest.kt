package app.findtheirphone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The app's side of linking and ringing, against the real server code: see server/test/local.js. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("link", Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        val url = System.getenv("TEST_SERVER_URL")
        assumeTrue("Set TEST_SERVER_URL to run this", url != null)
        Server.url = url!!
    }

    /** Swaps between two phones that share this one test device. */
    private fun save() = prefs.all.toMap()

    private fun become(phone: Map<String, *>) = prefs.edit().clear().apply {
        phone.forEach { (k, v) -> if (v is Long) putLong(k, v) else putString(k, v as String) }
    }.commit()

    @Test
    fun linkRingReportAndUnlink() {
        val code = Server.link(context, "A", "push-a")
        assertNull(Server.state(context).partner)
        val a = save()

        assertEquals("A", Server.join(context, "B", "push-b", code.lowercase()).partner)
        val b = save()

        become(a)
        assertEquals("B", Server.state(context).partner)
        val sent = Server.ring(context, 40)
        assertEquals("sent", sent.ringStatus)

        become(b)
        Server.report(context, sent.ring!!, "ringing")
        become(a)
        assertEquals("ringing", Server.state(context).ringStatus)
        assertEquals("stopped", Server.stop(context).ringStatus)

        become(b)
        Server.unlink(context)
        assertFalse(Server.linked(context))
        become(a)
        assertEquals(401, assertThrows(ServerProblem::class.java) { Server.ring(context, 40) }.status)
        assertFalse(Server.linked(context))
    }

    @Test
    fun wrongCodeSaysSo() {
        val e = assertThrows(ServerProblem::class.java) { Server.join(context, "B", "push-b", "WRONG") }
        assertEquals("That code is wrong or has expired. Ask for a new one.", e.message)
    }
}
