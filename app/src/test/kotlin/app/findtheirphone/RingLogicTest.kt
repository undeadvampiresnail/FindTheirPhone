package app.findtheirphone

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** The S9's Android 10 and a newer one. Real sound is checked by RingTest on an emulator. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 34])
class RingLogicTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    private fun volume() = audio.getStreamVolume(AudioManager.STREAM_ALARM)
    private val loudest = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
    private fun service() = Robolectric.buildService(RingService::class.java, Intent()).create()

    @Test
    fun ringRaisesTheVolumeAndPutsItBack() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0)
        val s = service().startCommand(0, 1)
        assertTrue(RingService.ringing)
        assertEquals(loudest, volume())
        val shown = shadowOf(s.get()).lastForegroundNotification
        assertNotNull(shown.fullScreenIntent)
        assertEquals("Stop", shown.actions.single().title)

        s.destroy()
        assertFalse(RingService.ringing)
        assertEquals(1, volume())
    }

    @Test
    fun secondRingKeepsTheFirstVolume() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 2, 0)
        service().startCommand(0, 1).startCommand(0, 2).destroy()
        assertEquals(2, volume())
    }

    @Test
    fun ringEndsByItself() {
        val s = service().startCommand(0, 1)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(RingService.MAX_RING_MS - 1000))
        assertFalse(shadowOf(s.get()).isStoppedBySelf)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertTrue(shadowOf(s.get()).isStoppedBySelf)
        s.destroy()
    }

    @Test
    fun turnsOffTotalSilenceOnlyWithAccess() {
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
        shadowOf(notifications).setNotificationPolicyAccessGranted(false)
        assertFalse(SoundOverride(context).liftDoNotDisturb())
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        assertTrue(SoundOverride(context).liftDoNotDisturb())
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, notifications.currentInterruptionFilter)
    }

    @Test
    fun testAlarmIsSetForTheChosenTime() {
        val before = System.currentTimeMillis()
        AlarmReceiver.ringIn(context, 10)
        val next = context.getSystemService(AlarmManager::class.java).nextAlarmClock
        assertTrue(next.triggerTime - before in 10_000..12_000)
    }

    @Test
    fun screensOpen() {
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val words = mutableListOf<String>()
        fun walk(v: View) {
            if (v is TextView) words += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(main.window.decorView)
        assertTrue(words.toString(), "Ring in 10 seconds" in words)
        // With nothing ringing, the Stop screen closes at once.
        assertTrue(Robolectric.buildActivity(RingActivity::class.java).setup().get().isFinishing)
    }
}
