package com.aura.launcher.apps

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import com.aura.launcher.R
import com.aura.launcher.browser.BrowserActivity
import com.aura.launcher.notes.ListsActivity
import com.aura.launcher.notes.NotesActivity

/**
 * The apps that live inside the launcher. They are opened from Settings › Apps
 * and stay out of the drawer's list; the search, a gesture, the home screen
 * and the assistant reach them like any other app.
 */
enum class OwnApp(val screen: Class<out Activity>, @StringRes val title: Int) {
    NOTES(NotesActivity::class.java, R.string.notes_title),
    LISTS(ListsActivity::class.java, R.string.lists_title),
    BROWSER(BrowserActivity::class.java, R.string.browser_title);

    fun open(context: Context) = context.startActivity(
        Intent(context, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), com.aura.launcher.ui.LaunchReveal.options(),
    )

    companion object {
        private val screens = entries.map { it.screen.name }.toSet()

        /** One of the launcher's own screens that is an app to the person (the home screen is not). */
        fun has(className: String) = className in screens
    }
}
