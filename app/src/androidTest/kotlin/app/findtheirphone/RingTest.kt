package app.findtheirphone

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RingTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val audio = context.getSystemService(AudioManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    private fun shell(command: String) {
        val out = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(out).use { it.readBytes() }
    }

    private fun waitFor(what: String, seconds: Int = 10, check: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        while (SystemClock.elapsedRealtime() < end) {
            if (check()) return
            SystemClock.sleep(100)
        }
        assertTrue("Timed out waiting for: $what", check())
    }

    private fun alarmPlaying() =
        audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }

    private fun ring(volume: Int) = context.startForegroundService(RingService.intent(context, volume))

    private fun volume() = audio.getStreamVolume(AudioManager.STREAM_ALARM)
    private val loudest = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)

    @Before
    fun setUp() {
        shell("cmd notification allow_dnd ${context.packageName}")
        waitFor("Do Not Disturb access") { notifications.isNotificationPolicyAccessGranted }
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        waitFor("Do Not Disturb off") { notifications.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL }
    }

    @After
    fun tearDown() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { RingService.stop() }
        waitFor("the ring to end") { !RingService.ringing }
    }

    @Test
    fun ringsAtFullVolumeThenPutsTheVolumeBack() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMinVolume(AudioManager.STREAM_ALARM), 0)
        val before = volume()
        assertTrue(before < loudest)

        ring(100)
        waitFor("the alarm to play at full volume") { alarmPlaying() && volume() == loudest }

        InstrumentationRegistry.getInstrumentation().runOnMainSync { RingService.stop() }
        waitFor("the alarm to stop") { !RingService.ringing && !alarmPlaying() }
        assertEquals(before, volume())
    }

    @Test
    fun ringsAtTheChosenVolume() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, loudest, 0)
        ring(30)
        waitFor("a quieter alarm") { alarmPlaying() && volume() == SoundOverride.step(30, loudest) }
        SystemClock.sleep(1000)
        assertEquals(SoundOverride.step(30, loudest), volume())
    }

    @Test
    fun playsAPickedSoundAndRefusesAFileThatIsNotOne() {
        val picked = File(context.cacheDir, "mine.wav")
        context.resources.openRawResource(R.raw.chime).use { from -> picked.outputStream().use { from.copyTo(it) } }
        val broken = File(context.cacheDir, "broken.mp3").apply { writeText("not a sound") }
        try {
            RingSound.pick(context, Uri.fromFile(picked))
            assertTrue(RingSound.name(context) != null)
            assertTrue(runCatching { RingSound.pick(context, Uri.fromFile(broken)) }.isFailure)
            ring(30)
            waitFor("the picked sound to play") { alarmPlaying() }
        } finally {
            RingSound.useChime(context)
        }
        assertEquals(null, RingSound.name(context))
    }

    @Test
    fun ringsThroughTotalSilence() {
        // Android 10 has no shell command for this.
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
        waitFor("total silence") { notifications.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE }

        ring(100)
        waitFor("the alarm to play") { alarmPlaying() && volume() == loudest }
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, notifications.currentInterruptionFilter)
    }

    @Test
    fun aSetAlarmRingsWithTheScreenOff() {
        shell("input keyevent KEYCODE_SLEEP")
        AlarmReceiver.ringIn(context, 8, 100)
        waitFor("the set alarm to ring", 30) { alarmPlaying() && volume() == loudest }
    }
}
