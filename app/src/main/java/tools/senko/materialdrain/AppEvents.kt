package tools.senko.materialdrain

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import tools.senko.materialdrain.files.OpenableDownload
import androidx.annotation.StringRes
import tools.senko.materialdrain.R

/** What the button on a snackbar does. */
sealed class UiMessageAction(@StringRes val labelRes: Int) {
    /** Opens a finished download. */
    data class OpenDownload(val download: OpenableDownload) : UiMessageAction(R.string.browser_open)

    /** Starts again what failed, e.g. a download. */
    class Retry(val retry: () -> Unit) : UiMessageAction(R.string.media_try_again)

    /** Takes back what was just done, e.g. a song closed from the miniplayer. */
    class Undo(val undo: () -> Unit) : UiMessageAction(R.string.app_undo)
}

/** A message for the snackbar: the outcome of something the user did. [long]: it stays a while longer (errors, summaries). */
data class UiMessage(val text: String, val long: Boolean = false, val action: UiMessageAction? = null, @StringRes val textRes: Int? = null)

/**
 * The messages the ViewModels have for the snackbar, shown one after another by App.kt. Each is shown once. A message sent
 * while no screen shows them (the activity being recreated, a download finishing in the background) waits for the next one.
 * A new kind of message only needs a [show] where it happens: nothing in App.kt has to change for it.
 */
class UiMessages {
    private val channel = Channel<UiMessage>(Channel.UNLIMITED)
    val messages: Flow<UiMessage> = channel.receiveAsFlow()

    fun show(text: String, long: Boolean = false, action: UiMessageAction? = null) {
        channel.trySend(UiMessage(text, long, action))
    }

    /** A message of the app's texts ([textRes]), read in the app's language when it's shown. */
    fun show(@StringRes textRes: Int, long: Boolean = false, action: UiMessageAction? = null) {
        channel.trySend(UiMessage("", long, action, textRes))
    }
}

/**
 * Says that files of the active host were changed (deleted, added to a folder or a list), so the screens which may show
 * them load them again. Whoever changes files calls [notifyChanged]; whoever shows them listens to [changes].
 */
class ContentChanges {
    // Several changes in a row are one reload
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    fun notifyChanged() {
        _changes.tryEmit(Unit)
    }

    private val _folderChanges = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /**
     * The hosts (their ids) whose folders may have changed, or were asked to be listed anew. Apart from [changes]: the
     * Filesystem tab which made the change has loaded it already.
     */
    val folderChanges: SharedFlow<String> = _folderChanges.asSharedFlow()

    fun notifyFoldersChanged(hostId: String) {
        _folderChanges.tryEmit(hostId)
    }
}
