package com.aura.launcher.notifications

/**
 * Whether the home screen is in front of somebody.
 *
 * What is drawn there (the shade, the player) is fed by callbacks that keep
 * coming all day: a download redraws its progress several times a second, a
 * player reports every state change. Each one used to be read in full, across
 * processes and pictures included, behind whatever app was really in use. Now
 * they only leave a mark, and the home screen reads once as it comes back.
 */
object HomeOnScreen {
    @Volatile
    var visible = false
        private set

    /** The launcher came to the front: catch up with what was missed. */
    fun shown() {
        visible = true
        AuraNotificationListener.instance?.catchUp()
    }

    fun hidden() {
        visible = false
    }
}
