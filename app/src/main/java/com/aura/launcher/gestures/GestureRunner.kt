package com.aura.launcher.gestures

import android.content.Intent
import android.util.Log
import com.aura.launcher.AuraApp
import com.aura.launcher.apps.AppEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Running a gesture: opening its app. */
object GestureRunner {

    suspend fun run(app: AuraApp, gesture: Gesture) {
        Log.i(TAG, "gesture ${gesture.name}: ${gesture.actions.size} step(s)")
        for (action in gesture.actions) {
            runCatching { perform(app, action) }
                .onFailure { Log.w(TAG, "Step failed: ${action.summary()}", it) }
        }
    }

    private suspend fun perform(app: AuraApp, action: GestureAction) = when (action) {
        is GestureAction.OpenApp -> withContext(Dispatchers.Main) {
            val entry = pick(app.appRepository.apps.value, action)
            if (entry != null) app.appRepository.launch(entry)
            else launchByPackage(app, action.packageName, action.label)
        }
    }

    /** The app a gesture opens: the very screen it was made for, else the one with its name, else the package's first. */
    internal fun pick(apps: List<AppEntry>, action: GestureAction.OpenApp): AppEntry? {
        val there = apps.filter { it.packageName == action.packageName }
        return there.firstOrNull { it.className == action.className } ?: there.firstOrNull { it.label == action.label } ?: there.firstOrNull()
    }

    private fun launchByPackage(app: AuraApp, packageName: String, label: String) {
        runCatching {
            app.packageManager.getLaunchIntentForPackage(packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ?.let { app.startActivity(it) }
        }.onFailure { Log.w(TAG, "Could not open $label", it) }
    }

    private const val TAG = "GestureRunner"
}
