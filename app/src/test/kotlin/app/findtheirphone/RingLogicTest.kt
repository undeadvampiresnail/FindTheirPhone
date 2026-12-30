package app.findtheirphone

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    private fun service(volume: Int = 100, ring: String? = null) =
        Robolectric.buildService(RingService::class.java, RingService.intent(context, volume, ring)).create()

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
    fun ringsAtTheChosenVolume() {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, loudest, 0)
        val s = service(volume = 10).startCommand(0, 1)
        assertEquals(1, volume())
        s.destroy()
        assertEquals(loudest, volume())
    }

    @Test
    fun volumeStepsAreNeverSilent() {
        assertEquals(1, SoundOverride.step(1, 7))
        assertEquals(4, SoundOverride.step(50, 7))
        assertEquals(7, SoundOverride.step(100, 7))
        assertEquals(15, SoundOverride.step(100, 15))
    }

    @Test
    fun belowTheFirstStepItKeepsGettingQuieter() {
        assertEquals(1f, SoundOverride.gain(100, 7), 0f)
        assertEquals(1f, SoundOverride.gain(20, 7), 0f)
        assertEquals(0.35f, SoundOverride.gain(5, 7), 0.001f)
        assertEquals(0.07f, SoundOverride.gain(1, 7), 0.001f)
    }

    @Test
    fun aRingStoppedBeforeItStartedStaysQuiet() {
        Server.url = "http://127.0.0.1:1"
        context.getSharedPreferences("link", Context.MODE_PRIVATE).edit().putString("auth", "x").commit()
        val push = Robolectric.buildService(PushService::class.java).get()
        push.handle(mapOf("type" to "stop", "ring" to "r1"))
        push.handle(mapOf("type" to "ring", "ring" to "r1", "volume" to "50"))
        assertNull(shadowOf(context as Application).nextStartedService)
        service(ring = "r1").startCommand(0, 1)
        assertFalse(RingService.ringing)

        push.handle(mapOf("type" to "ring", "ring" to "r2", "volume" to "50", "name" to "A"))
        val started = shadowOf(context as Application).nextStartedService
        assertEquals(50, started.getIntExtra("volume", 0))
        push.handle(mapOf("type" to "ring", "ring" to "r2", "volume" to "50"))
        assertNull(shadowOf(context as Application).nextStartedService)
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
        AlarmReceiver.ringIn(context, 10, 60)
        val next = context.getSystemService(AlarmManager::class.java).nextAlarmClock
        assertTrue(next.triggerTime - before in 10_000..12_000)
    }

    @Test
    fun screensOpen() {
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        fun words() = all(main.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
        all(main.window.decorView).single { it.contentDescription == "Settings" }.performClick()
        assertTrue(words().toString(), "Ring this phone in 10 seconds" in words())
        @Suppress("DEPRECATION")
        main.onBackPressed()
        assertFalse(words().toString(), "Ring this phone in 10 seconds" in words())
        // With nothing ringing, the Stop screen closes at once.
        assertTrue(Robolectric.buildActivity(RingActivity::class.java).setup().get().isFinishing)
    }
}
