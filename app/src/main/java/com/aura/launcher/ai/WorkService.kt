package com.aura.launcher.ai

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.aura.launcher.AuraApp
import com.aura.launcher.R
import com.aura.launcher.assist.AssistActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The assistant at work with nobody looking: the card was closed, another app
 * is in front, the screen went dark, or something it follows came due.
 *
 * Android takes the network and the processor away from an app in that
 * position (at once in battery saver, within minutes otherwise), and a task in
 * the browser stopped halfway. This service is what says that there is work:
 * a quiet line in the shade with a way to stop it, there only while it lasts.
 */
class WorkService : Service() {

    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var awake: PowerManager.WakeLock? = null
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as AuraApp
        // Always first: Android gives a service started this way a few seconds to say what it is.
        if (!show(getString(R.string.work_title))) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == STOP) {
            app.assistant.cancel()
            app.follows.stopLooking()
        }
        if (awake == null) awake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "launcher:work").apply { setReferenceCounted(false); runCatching { acquire(LONGEST_MS) } }
        if (!watching) {
            watching = true
            scope.launch {
                combine(app.assistant.state, app.follows.looking) { state, following ->
                    if (state.working != null) state.turns.lastOrNull()?.let { it.steps.lastOrNull() ?: it.question }.orEmpty()
                    else following?.title
                }.distinctUntilChanged().collect { doing -> if (doing == null) stopSelf() else show(doing.ifBlank { getString(R.string.work_title) }) }
            }
        }
        return START_NOT_STICKY
    }

    private fun show(doing: String): Boolean = runCatching {
        Reminders.channel(this, CHANNEL, getString(R.string.work_channel), NotificationManager.IMPORTANCE_LOW)
        val open = PendingIntent.getActivity(
            this, ID, Intent(this, AssistActivity::class.java).putExtra(AssistActivity.EXTRA_SHOW, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(this, ID, Intent(this, WorkService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle(doing.take(120))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, getString(R.string.assist_stop), stop)
            .build()
        ServiceCompat.startForeground(this, ID, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
    }.onFailure { Log.w(TAG, "Working without the service", it) }.isSuccess

    override fun onDestroy() {
        scope.cancel()
        awake?.let { if (it.isHeld) it.release() }
        awake = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WorkService"
        private const val CHANNEL = "work"
        private const val ID = 6_200
        private const val STOP = "stop"
        private const val LONGEST_MS = 20 * 60 * 1000L

        /**
         * Work goes on without a screen from here. Asked for while the app is
         * still (or was a moment ago) in sight, or from an exact alarm: at any
         * other time Android says no, and the work goes on as far as it can.
         */
        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, WorkService::class.java)) }
                .onFailure { Log.w(TAG, "Not allowed to start now", it) }
        }
    }
}
