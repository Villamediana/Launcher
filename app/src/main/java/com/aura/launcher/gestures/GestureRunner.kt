package com.aura.launcher.gestures

import android.content.Intent
import android.util.Log
import com.aura.launcher.AuraApp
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
            val entry = app.appRepository.apps.value
                .firstOrNull { it.packageName == action.packageName }
            if (entry != null) app.appRepository.launch(entry)
            else launchByPackage(app, action.packageName, action.label)
        }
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
