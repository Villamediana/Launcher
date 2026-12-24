package com.aura.launcher.ai

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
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
import com.aura.launcher.MainActivity
import com.aura.launcher.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Reminders the assistant sets ("me lembra às 18h de ligar pra Ana"): a
 * notification at that time, kept in a small list so a restart does not lose
 * them. Exact when the phone allows exact alarms, otherwise within minutes.
 */
object Reminders {
    @Serializable
    data class Item(val id: Int, val at: Long, val text: String)

    private const val PREFS = "reminders"
    private const val LIST = "list"
    const val CHANNEL = "reminders"
    private val json = Json { ignoreUnknownKeys = true }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun all(c: Context): List<Item> = runCatching {
        json.decodeFromString(ListSerializer(Item.serializer()), prefs(c).getString(LIST, "[]")!!)
    }.getOrDefault(emptyList()).sortedBy { it.at }

    @Synchronized
    private fun save(c: Context, items: List<Item>) {
        prefs(c).edit().putString(LIST, json.encodeToString(ListSerializer(Item.serializer()), items)).apply()
    }

    @Synchronized
    fun add(c: Context, text: String, at: Long): Item {
        val items = all(c)
        val item = Item((items.maxOfOrNull { it.id } ?: 0) + 1, at, text)
        save(c, items + item)
        schedule(c, item)
        return item
    }

    @Synchronized
    fun cancel(c: Context, id: Int): Boolean {
        val items = all(c)
        val item = items.firstOrNull { it.id == id } ?: return false
        save(c, items - item)
        c.getSystemService(AlarmManager::class.java)?.cancel(pending(c, item))
        return true
    }

    @Synchronized
    fun fired(c: Context, id: Int) = save(c, all(c).filterNot { it.id == id })

    fun rescheduleAll(c: Context) = all(c).forEach { schedule(c, it) }

    private fun pending(c: Context, item: Item) = PendingIntent.getBroadcast(
        c, item.id,
        Intent(c, ReminderReceiver::class.java).setAction(ACTION).putExtra("id", item.id).putExtra("text", item.text),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun exactAllowed(c: Context): Boolean {
        val am = c.getSystemService(AlarmManager::class.java) ?: return false
        return Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
    }

    private fun schedule(c: Context, item: Item) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val at = maxOf(item.at, System.currentTimeMillis() + 1_000)
        if (exactAllowed(c)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(c, item))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(c, item))
    }

    fun channel(c: Context, id: String, name: String, importance: Int) {
        if (Build.VERSION.SDK_INT < 26) return
        c.getSystemService(NotificationManager::class.java)?.createNotificationChannel(NotificationChannel(id, name, importance))
    }

    fun notify(c: Context, id: Int, text: String) {
        channel(c, CHANNEL, c.getString(R.string.reminders_channel), NotificationManager.IMPORTANCE_HIGH)
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(c.getString(R.string.reminder_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        post(c, REMINDER_BASE + id, n)
    }

    /** Shows it if the person lets this app notify; before Android 13 the check reads the app's switch in the settings. */
    fun post(c: Context, id: Int, n: Notification) {
        if (ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        runCatching { NotificationManagerCompat.from(c).notify(id, n) }
    }

    const val ACTION = "com.aura.launcher.REMINDER"
    private const val REMINDER_BASE = 7_000
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Reminders.ACTION -> {
                val id = intent.getIntExtra("id", -1)
                Reminders.notify(context, id, intent.getStringExtra("text").orEmpty())
                Reminders.fired(context, id)
            }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> {
                Reminders.rescheduleAll(context)
                (context.applicationContext as com.aura.launcher.AuraApp).follows.arm()
            }
        }
    }
}
