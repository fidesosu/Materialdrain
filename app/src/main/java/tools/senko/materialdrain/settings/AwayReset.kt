package tools.senko.materialdrain.settings

/**
 * Starts the app fresh when it comes back after being away longer than AppSettings.freshStartAfterMinutes: the folders,
 * the open list and details and the scroll go back to the start (see AppSettings.startFresh), and the screen to the one
 * "Open on" opens on. Short absences keep everything where it was.
 *
 * Unlike AppLock, the time the app left is kept in the preferences as the wall clock's time, so it also counts when
 * Android closed the app in the meantime. A clock set back never starts fresh.
 */
class AwayReset(private val settings: AppSettings, private val now: () -> Long = System::currentTimeMillis) {

    /** The app went to the background. */
    fun onStopped() {
        settings.leftAt = now()
    }

    /** The app came to the front, or opened: starts fresh when it was away long enough. */
    fun onStarted() {
        val time = now()
        if (wasAway(settings.leftAt, time, settings.freshStartAfterMinutes.value)) settings.startFresh(time)
        // Counted once: the next start measures from the next time the app leaves
        settings.leftAt = 0L
    }

    companion object {
        /** Whether the app, gone at [leftAt] (0 for not known), was away at least [minutes] at [now]; never for 0 minutes. */
        fun wasAway(leftAt: Long, now: Long, minutes: Int): Boolean =
            minutes > 0 && leftAt > 0 && now >= leftAt && now - leftAt >= minutes * 60_000L
    }
}
