package com.basem.qiyam

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReminderTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val london = ZoneId.of("Europe/London")

    @Test fun nextTimeIsTonightOrTomorrow() {
        val at = { t: String -> NightlyReminder.nextAt(ZonedDateTime.parse(t), 21 * 60 + 30).toString() }
        assertEquals("2026-12-09T21:30Z[Europe/London]", at("2026-12-09T18:00Z[Europe/London]"))
        assertEquals("2026-12-10T21:30Z[Europe/London]", at("2026-12-09T21:30Z[Europe/London]"))
        assertEquals("2026-12-10T21:30Z[Europe/London]", at("2026-12-09T23:10Z[Europe/London]"))
    }

    @Test fun listsOnlyWhatYouStillNeedToTick() {
        val now = Instant.parse("2026-12-09T21:30:00Z")
        fun item(id: String, title: String, kind: ItemKind, done: Float = 0f, time: Instant = now.minusSeconds(3600), w: Int = 1) =
            TodayItem(id, title, "", Pillar.DEEN, time, w, done, kind)
        val items = listOf(
            item("isha", "Isha", ItemKind.PRAYER),
            item("asr", "Asr", ItemKind.PRAYER, done = 1f),
            item("steps", "Steps", ItemKind.AUTO),                       // fills itself in
            item("qiyam", "Qiyam", ItemKind.QIYAM),                      // tonight, not yet
            item("rev", "Quran: revise", ItemKind.TOGGLE, time = now.plusSeconds(600)), // not due
            item("gym", "Gym (rest day)", ItemKind.GYM, w = 0),          // optional
            item("adhkar_pm", "Evening adhkar", ItemKind.TOGGLE, time = now.minusSeconds(7200)),
        )
        assertEquals(listOf("Evening adhkar", "Isha"), NightlyReminder.missing(items, now))
        assertEquals("Not logged yet: Evening adhkar, Isha", NightlyReminder.message(listOf("Evening adhkar", "Isha")))
        assertEquals("Not logged yet: A, B, C and 2 more", NightlyReminder.message(listOf("A", "B", "C", "D", "E")))
        assertNull(NightlyReminder.message(emptyList()))
    }

    @Test fun schedulingBooksOneAlarmAndSwitchingOffClearsIt() {
        val am = shadowOf(ctx.getSystemService(AlarmManager::class.java))
        fun ours() = am.scheduledAlarms.count {
            shadowOf(it.operation).savedIntent.component?.className == ReminderReceiver::class.java.name
        }
        NightlyReminder.set(ctx, true, 22 * 60)
        NightlyReminder.set(ctx, true, 22 * 60)   // setting it again replaces, never doubles
        assertEquals(1, ours())
        NightlyReminder.set(ctx, false, 22 * 60)
        assertEquals(0, ours())
        NightlyReminder.set(ctx, true, NightlyReminder.DEFAULT_MINUTES)
    }

    @Test fun firingAtNightShowsWhatsMissing() {
        shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val text = NightlyReminder.fire(ctx, Instant.parse("2026-12-09T21:30:00Z"))
        assertNotNull(text)
        assertTrue(text!!.startsWith("Not logged yet:"))
        val nm = shadowOf(ctx.getSystemService(NotificationManager::class.java))
        assertEquals(1, nm.allNotifications.size)
    }
}
