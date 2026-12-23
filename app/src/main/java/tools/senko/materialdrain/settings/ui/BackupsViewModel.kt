package tools.senko.materialdrain.settings.ui

import android.content.res.Resources
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tools.senko.materialdrain.R
import tools.senko.materialdrain.UiMessages
import tools.senko.materialdrain.backup.BackupException
import tools.senko.materialdrain.backup.BackupStore
import tools.senko.materialdrain.backup.SavedBackup

data class BackupsUiState(
    /** One is being made, opened or restored. */
    val busy: Boolean = false,
    /** The backups whose files are gone, by their ids. */
    val missing: Set<String> = emptySet(),
    /** The backups whose files the app can delete, by their ids. */
    val deletable: Set<String> = emptySet(),
    /** The backup whose card is unfolded: the one just made or opened, or tapped. */
    val expandedId: String? = null,
    /** The backup the user is asked about before it's restored. */
    val confirming: SavedBackup? = null,
    /** The user is asked for the name of a new one. */
    val naming: Boolean = false,
    /** The backup the user is asked about before it's removed. */
    val removing: SavedBackup? = null
)

/** Backs the Backups page of the settings (see BackupsSection). */
class BackupsViewModel(
    private val resources: Resources,
    private val store: BackupStore,
    private val messages: UiMessages
) : ViewModel() {

    val backups: StateFlow<List<SavedBackup>> = store.backups

    private val _uiState = MutableStateFlow(BackupsUiState())
    val uiState: StateFlow<BackupsUiState> = _uiState.asStateFlow()

    /** Looks at the files, whenever the page is shown: they can be deleted, moved or renamed in another app. */
    fun checkFiles() {
        viewModelScope.launch {
            val files = store.check()
            _uiState.update { it.copy(missing = files.missing, deletable = files.deletable) }
        }
    }

    fun toggle(backup: SavedBackup) = _uiState.update { it.copy(expandedId = if (it.expandedId == backup.id) null else backup.id) }

    fun askName() = _uiState.update { it.copy(naming = true) }

    fun cancelName() = _uiState.update { it.copy(naming = false) }

    /** Makes a backup called [name], or by the time when that's empty. */
    fun create(name: String) {
        cancelName()
        work(R.string.settings_backup_failed) {
            val backup = store.create(name)
            _uiState.update { it.copy(expandedId = backup.id, deletable = it.deletable + backup.id) }
            messages.show(resources.getString(R.string.settings_backup_saved, backup.path))
        }
    }

    fun open(uri: Uri) = work(R.string.settings_backup_unreadable) {
        val backup = store.open(uri)
        _uiState.update { it.copy(expandedId = backup.id) }
        checkFiles()
    }

    fun askRestore(backup: SavedBackup) = _uiState.update { it.copy(confirming = backup) }

    fun cancelRestore() = _uiState.update { it.copy(confirming = null) }

    fun restore() {
        val backup = _uiState.value.confirming ?: return
        cancelRestore()
        work(R.string.settings_backup_unreadable) {
            val outcome = store.restore(backup)
            val restored = resources.getString(R.string.settings_backup_restored)
            val signIn = outcome.signInAgain.takeIf { it.isNotEmpty() }?.let { resources.getString(R.string.settings_backup_sign_in_again, it.joinToString(", ")) }
            messages.show(listOfNotNull(restored, signIn).joinToString(" "), long = signIn != null)
        }
    }

    fun askRemove(backup: SavedBackup) = _uiState.update { it.copy(removing = backup) }

    fun cancelRemove() = _uiState.update { it.copy(removing = null) }

    /** Takes the backup asked about off the list, and with [deleteFile] deletes its file too. */
    fun remove(deleteFile: Boolean) {
        val backup = _uiState.value.removing ?: return
        val gone = backup.id in _uiState.value.missing
        cancelRemove()
        work(R.string.settings_backup_not_deleted) {
            store.remove(backup, deleteFile)
            _uiState.update { it.copy(missing = it.missing - backup.id, deletable = it.deletable - backup.id) }
            messages.show(
                when {
                    deleteFile -> R.string.settings_backup_deleted
                    gone -> R.string.settings_backup_removed_file_gone
                    else -> R.string.settings_backup_removed
                }
            )
        }
    }

    /** Runs [action] unless another is running, and says why it failed: [failed], or what's wrong with the file. */
    private fun work(failed: Int, action: suspend () -> Unit) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupException) {
                messages.show(
                    when (e.reason) {
                        BackupException.Reason.NOT_A_BACKUP -> R.string.settings_not_a_backup
                        BackupException.Reason.NEWER_APP -> R.string.settings_backup_of_newer_app
                    },
                    long = true
                )
            } catch (e: Exception) {
                Log.e("Backups", "failed", e)
                messages.show(failed, long = true)
                checkFiles()
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }
}
