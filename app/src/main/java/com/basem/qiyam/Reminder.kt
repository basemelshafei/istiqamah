package com.basem.qiyam

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * The nightly "log your day" reminder. It fires once a night at your chosen time, names what you
 * haven't logged yet, and stays quiet when everything is already in.
 */
object NightlyReminder {
    const val CHANNEL = "nightly"
    private const val ID = 4201
    const val DEFAULT_MINUTES = 21 * 60 + 30

    fun enabled(p: Prefs) = p.getBool("remindOn", true)
    fun minutes(p: Prefs) = p.getInt("remindAt", DEFAULT_MINUTES)

    fun set(ctx: Context, on: Boolean, minutes: Int) {
        val p = Prefs(ctx)
        p.putBool("remindOn", on); p.putInt("remindAt", minutes)
        schedule(ctx)
    }

    /** The next moment the reminder should fire (today if still ahead, otherwise tomorrow). */
    fun nextAt(now: ZonedDateTime, minutes: Int): ZonedDateTime {
        val today = now.with(LocalTime.of(minutes / 60, minutes % 60)).withSecond(0).withNano(0)
        return if (today.isAfter(now)) today else today.plusDays(1)
    }

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(
        ctx, ID, Intent(ctx, ReminderReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Sets (or clears) tonight's alarm. Safe to call any time; it replaces the previous one. */
    fun schedule(ctx: Context) {
        val p = Prefs(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = pending(ctx)
        am.cancel(pi)
        if (!enabled(p)) return
        val at = nextAt(ZonedDateTime.now(p.zone), minutes(p)).toInstant().toEpochMilli()
        // Inexact but allowed in Doze: it may arrive a few minutes late, never early, and costs no battery.
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** What's still to log today: things you tick yourself whose time has come. */
    fun missing(items: List<TodayItem>, now: Instant): List<String> = items.filter {
        it.weight > 0 && it.progress < 1f && !it.time.isAfter(now) &&
            it.kind != ItemKind.AUTO && it.kind != ItemKind.CODE && it.kind != ItemKind.QIYAM
    }.sortedBy { it.time }.map { it.title }

    /** The notification text, or null when there's nothing left to log. */
    fun message(missing: List<String>): String? = when {
        missing.isEmpty() -> null
        missing.size <= 4 -> "Not logged yet: " + missing.joinToString(", ")
        else -> "Not logged yet: " + missing.take(3).joinToString(", ") + " and ${missing.size - 3} more"
    }

    fun canNotify(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Builds and shows tonight's reminder. Returns the text shown, or null if nothing was shown. */
    fun fire(ctx: Context, now: Instant = Instant.now()): String? {
        val p = Prefs(ctx)
        if (!enabled(p)) return null
        val day = p.dayAt(now)
        val text = message(missing(Plan.items(p, DayLog(ctx), day, p.zone), now)) ?: return null
        if (!canNotify(ctx)) return null
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Nightly reminder", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "A reminder each night to log your day" },
        )
        val open = PendingIntent.getActivity(
            ctx, ID, Intent(ctx, MainActivity::class.java).putExtra("tab", "today")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Log your day")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(ID, n) }
        return text
    }
}

/** Fires each night, then books the next night. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            // After a restart, an update or a clock change, book the reminder again.
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> NightlyReminder.schedule(ctx)
            else -> {
                runCatching { NightlyReminder.fire(ctx) }
                NightlyReminder.schedule(ctx)
            }
        }
    }
}
