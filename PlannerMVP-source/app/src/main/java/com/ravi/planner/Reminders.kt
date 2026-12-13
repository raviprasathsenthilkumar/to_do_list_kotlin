package com.ravi.planner

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.ravi.planner.data.Reminder
import com.ravi.planner.data.Repo
import com.ravi.planner.ui.EditorActivity

/** Local reminders with AlarmManager, so they work offline. */
object Reminders {
    private const val CHANNEL = "reminders"

    private fun intent(context: Context, r: Reminder): PendingIntent = PendingIntent.getBroadcast(
        context, r.id.hashCode(),
        Intent(context, ReminderReceiver::class.java).putExtra("id", r.id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun schedule(context: Context, r: Reminder) {
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        // Inexact but Doze-friendly, so no exact-alarm permission is needed.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.remindAt, intent(context, r))
    }

    fun cancel(context: Context, r: Reminder) {
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(intent(context, r))
    }

    /** Alarms are lost on reboot and on app update, so re-arm everything still pending. */
    fun rescheduleAll(context: Context) {
        Repo.get(context).db.reminders("enabled=1", emptyArray()).forEach { schedule(context, it) }
    }

    fun show(context: Context, r: Reminder) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val open = PendingIntent.getActivity(
            context, r.id.hashCode(),
            Intent(context, EditorActivity::class.java).putExtra("id", r.plannerId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder(context, manager)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle(r.title)
            .setContentText("Planner reminder")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
            .let { manager.notify(r.id.hashCode(), it) }
    }

    /** Channels are API 26+. Reflection lets the same source also build against an older android.jar. */
    private fun builder(context: Context, manager: NotificationManager): Notification.Builder {
        if (Build.VERSION.SDK_INT < 26) return Notification.Builder(context)
        val channelClass = Class.forName("android.app.NotificationChannel")
        val channel = channelClass
            .getConstructor(String::class.java, CharSequence::class.java, Int::class.javaPrimitiveType)
            .newInstance(CHANNEL, "Reminders", 4)
        NotificationManager::class.java.getMethod("createNotificationChannel", channelClass).invoke(manager, channel)
        return Notification.Builder::class.java
            .getConstructor(Context::class.java, String::class.java)
            .newInstance(context, CHANNEL)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val db = Repo.get(context).db
        val id = intent.getStringExtra("id") ?: return
        val r = db.reminders("id=? and enabled=1", arrayOf(id)).firstOrNull() ?: return
        if (db.planner(r.plannerId)?.deleted != false) return
        Reminders.show(context, r)
        db.saveReminder(r.copy(enabled = false, dirty = true))
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Reminders.rescheduleAll(context)
        }
    }
}
