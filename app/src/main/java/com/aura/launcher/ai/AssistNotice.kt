package com.aura.launcher.ai

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.aura.launcher.R
import com.aura.launcher.assist.AssistActivity

/** A question that went on with the card closed has finished: what it said, a tap away. */
object AssistNotice {
    private const val CHANNEL = "assistant"
    private const val ID = 6_100

    fun done(context: Context, turn: Turn, secret: Boolean = false) {
        val c = context.applicationContext
        Reminders.channel(c, CHANNEL, c.getString(R.string.assist_channel), NotificationManager.IMPORTANCE_DEFAULT)
        val text = if (secret) c.getString(R.string.assist_done_tap) else (turn.error ?: turn.answer).replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "$1").replace(Regex("[*#`>]"), "").trim()
            .ifBlank { turn.steps.lastOrNull().orEmpty() }
        val open = PendingIntent.getActivity(
            c, 0,
            Intent(c, AssistActivity::class.java).putExtra(AssistActivity.EXTRA_SHOW, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(turn.question.ifBlank { c.getString(R.string.assist_done_title) })
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(1_000)))
            .setContentIntent(open)
            .setAutoCancel(true)
            // The lock screen only says that an answer is ready.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(c.getString(R.string.assist_done_title)).build(),
            )
            .build()
        runCatching { NotificationManagerCompat.from(c).notify(ID, n) }
    }

    fun clear(context: Context) = runCatching { NotificationManagerCompat.from(context).cancel(ID) }
}
