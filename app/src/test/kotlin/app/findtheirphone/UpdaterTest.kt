package app.findtheirphone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdaterTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val apk = ByteArray(200_000) { it.toByte() }
    private var latest = ""
    private val asked = mutableListOf<String>()
    private lateinit var socket: ServerSocket

    @Before
    fun startSite() {
        socket = ServerSocket(0)
        Updater.url = "http://127.0.0.1:${socket.localPort}"
        thread(isDaemon = true) {
            while (true) {
                val s = try { socket.accept() } catch (_: IOException) { return@thread }
                s.use {
                    val from = it.getInputStream().bufferedReader()
                    val name = from.readLine().split(" ")[1]
                    while (from.readLine().isNotEmpty()) Unit
                    asked += name
                    val body = if (name == "/latest.json") latest.toByteArray() else apk
                    it.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(body)
                        flush()
                    }
                }
            }
        }
    }

    @After
    fun stopSite() = socket.close()

    private fun publish(build: Int, sha: String = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }) {
        latest = """{"build":$build,"notes":"Louder","sha256":"$sha"}"""
    }

    @Test
    fun downloadsANewerVersionOnce() {
        publish(8)
        val update = Updater.download(context, current = 7)!!
        assertEquals(8, update.build)
        assertEquals("Louder", update.notes)
        assertEquals(apk.toList(), update.file.readBytes().toList())
        Updater.download(context, current = 7)
        assertEquals(1, asked.count { it.endsWith(".apk") })
    }

    @Test
    fun ignoresTheSameOrAnOlderVersion() {
        publish(7)
        assertNull(Updater.download(context, current = 7))
        assertNull(Updater.download(context, current = 9))
        assertEquals(0, asked.count { it.endsWith(".apk") })
    }

    @Test
    fun refusesADamagedDownload() {
        publish(8, sha = "0".repeat(64))
        assertThrows(IOException::class.java) { Updater.download(context, current = 7) }
        assertEquals(0, File(context.cacheDir, "update").listFiles()!!.size)
    }

    @Test
    fun handsAndroidsInstallerTheDownloadedFile() {
        publish(8)
        val update = Updater.download(context, current = 7)!!
        val screen = Robolectric.buildActivity(Activity::class.java).get()
        Updater.openInstaller(screen, update)
        val opened = shadowOf(screen).nextStartedActivity
        assertEquals("application/vnd.android.package-archive", opened.type)
        assertTrue(opened.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(apk.toList(), context.contentResolver.openInputStream(opened.data!!)!!.use { it.readBytes() }.toList())
    }

    @Test
    fun keepsTheReasonWhenAndroidRefusesAnUpdate() {
        val refused = Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_BLOCKED)
            .putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "Blocked")
        UpdateResult().onReceive(context, refused)
        assertEquals("Blocked (code 2)", Updater.problem(context))
        Updater.setProblem(context, null)
        assertNull(Updater.problem(context))
    }
}
