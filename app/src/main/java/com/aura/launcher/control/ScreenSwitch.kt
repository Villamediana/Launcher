package com.aura.launcher.control

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Turning screen control on only while a task runs.
 *
 * Banks refuse to open while any accessibility service is on — that is why
 * the old one was removed. With WRITE_SECURE_SETTINGS (granted once from a
 * computer: `adb shell pm grant com.villamediana.launcher
 * android.permission.WRITE_SECURE_SETTINGS`) the launcher switches its
 * service on when a task starts and off a minute after it ends, so a bank
 * opened later finds nothing on.
 *
 * Without that grant the service is turned on by hand in Android's
 * Accessibility settings. It then stays on until a bank comes to the front,
 * where it switches itself off; a task asked for while it is off opens the
 * switch and starts once it is on.
 */
object ScreenSwitch {

    const val ADB_COMMAND = "adb shell pm grant com.villamediana.launcher android.permission.WRITE_SECURE_SETTINGS"

    fun canToggle(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    val isOn: Boolean get() = ScreenService.instance != null

    private fun component(context: Context) = ComponentName(context, ScreenService::class.java).flattenToString()

    private fun enabledList(context: Context): List<String> =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').filter { it.isNotBlank() }

    fun enabledInSettings(context: Context): Boolean = component(context) in enabledList(context)

    /** On, and connected. False when it cannot be switched on from here. */
    suspend fun turnOn(context: Context): Boolean {
        if (isOn) return true
        if (!canToggle(context)) return false
        return runCatching {
            val list = enabledList(context)
            val mine = component(context)
            if (mine !in list) {
                Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (list + mine).joinToString(":"))
            }
            Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            withTimeoutOrNull(4_000) { while (!isOn) delay(60) } != null
        }.onFailure { Log.w(TAG, "Could not switch on", it) }.getOrDefault(false)
    }

    fun turnOff(context: Context) {
        if (!canToggle(context)) return
        runCatching {
            val rest = enabledList(context).filter { it != component(context) }
            Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, rest.joinToString(":"))
            if (rest.isEmpty()) Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
        }.onFailure { Log.w(TAG, "Could not switch off", it) }
    }

    /**
     * A bank is about to open from the launcher: screen control goes first.
     *
     * Banks look for accessibility services the moment their process
     * starts, before any window shows — switching off when the bank's
     * screen appears is too late, and the bank has already warned. So the
     * service is switched off here, and [open] runs once Android has let it
     * go. True when the launch was taken over.
     */
    fun clearFor(context: Context, scope: CoroutineScope, packageName: String, open: () -> Unit): Boolean {
        if (!Protected.isProtected(context, packageName) || ScreenAgent.running) return false
        val service = ScreenService.instance
        val toggle = canToggle(context)
        if (service == null && !(toggle && enabledInSettings(context))) return false
        if (toggle) turnOff(context) else service?.disableSelf()
        scope.launch {
            withTimeoutOrNull(1_500) {
                while (ScreenService.instance != null || enabledInSettings(context)) delay(40)
            }
            // The bank's process reads the list Android hands out; give it a beat.
            delay(150)
            open()
        }
        return true
    }

    /** Android's accessibility list, with the launcher's row marked where the phone supports it. */
    fun openSettings(context: Context) {
        val key = component(context)
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .putExtra(":settings:fragment_args_key", key)
                    .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) })
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private const val TAG = "ScreenSwitch"
}
