package tools.senko.materialdrain.files

import tools.senko.materialdrain.provider.api.ErrorCodes
import kotlinx.coroutines.flow.update
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.FileList
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.StorageProvider
import tools.senko.materialdrain.R
import android.content.res.Resources

/**
 * Puts files of the account together on the host: into lists, new or not, and out of them, or into a folder of its
 * filesystem. Each action returns how it went, for the snackbar.
 */
internal class FileListEditor(private val res: Resources, private val provider: () -> StorageProvider) {

    /** Copies the files with [ids] into [directoryPath]. */
    suspend fun addToFolder(directoryPath: String, ids: List<String>): String {
        val response = provider().browse?.importFiles(directoryPath, ids)
            ?: ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, res.getString(R.string.files_this_host_can_t_add)))
        return when (response) {
            is ApiResponse.Success ->
                (if (ids.size == 1) res.getString(R.string.files_file_added_to) else res.getString(R.string.files_files_added_to, ids.size)) + directoryPath.trim('/')
            is ApiResponse.Error -> res.getString(R.string.files_could_not_add_the_files, response.error.orUnknown())
        }
    }

    /** Makes a list called [title] of the files with [ids]. */
    suspend fun create(title: String, ids: List<String>): String {
        val response = provider().lists?.create(title, ids)
            ?: ApiResponse.Error(ProviderError(ErrorCodes.NOT_SUPPORTED, res.getString(R.string.files_this_host_has_no_lists)))
        return when (response) {
            // With a link to the list, for the hosts that have one
            is ApiResponse.Success -> res.getString(R.string.files_list_created) + (provider().listShareUrl(response.data)?.let { ": $it" } ?: ".")
            is ApiResponse.Error -> res.getString(R.string.files_could_not_create_the_list, response.error.orUnknown())
        }
    }

    private fun ProviderError.orUnknown(): String = message.ifBlank { res.getString(R.string.common_unknown_error_lower) }

    /** Adds the files with [ids] to [list]; the ones in it already stay where they are. */
    suspend fun add(list: FileList, ids: List<String>): String {
        var added = 0
        val result = rewriteList(list) { current ->
            (current + ids).distinct().also { added = it.size - current.size }
        }
        return result.outcome {
            when (added) {
                0 -> res.getString(R.string.files_everything_was_in_already, list.title)
                1 -> res.getString(R.string.files_1_file_added_to, list.title)
                else -> res.getString(R.string.files_files_added_to_2, added, list.title)
            }
        }
    }

    /** Takes the files with [ids] out of [list], which is deleted when none are left. */
    suspend fun remove(list: FileList, ids: List<String>): String {
        val removeIds = ids.toSet()
        var removed = 0
        val result = rewriteList(list) { current ->
            current.filterNot { it in removeIds }.also { removed = current.size - it.size }
        }
        return result.outcome {
            when {
                result is ListRewrite.Deleted -> res.getString(R.string.files_the_list_was_deleted_it, list.title)
                removed == 1 -> res.getString(R.string.files_1_file_removed_from, list.title)
                else -> res.getString(R.string.files_files_removed_from, removed, list.title)
            }
        }
    }

    /** What came of giving a list other files. */
    private sealed class ListRewrite {
        object Updated : ListRewrite()
        object Deleted : ListRewrite()
        /** The list was replaced by a new one with another id, see [rewriteList]. */
        class Replaced(val newId: String) : ListRewrite()
        class Failed(val message: String) : ListRewrite()
    }

    /**
     * Gives a list other files: the current files are fetched, [transform] makes the new list of ids out of
     * them, and the list is changed in place. If the host doesn't accept that, the list is rebuilt: a new list
     * with the same title is created first and only when that worked the old one is deleted, so nothing is lost
     * when a step fails. A rebuilt list has a new id, so its old links stop working.
     */
    private suspend fun rewriteList(list: FileList, transform: (current: List<String>) -> List<String>): ListRewrite {
        val lists = provider().lists ?: return ListRewrite.Failed(res.getString(R.string.files_this_host_has_no_lists))
        val current = when (val response = lists.listContents(list.id)) {
            is ApiResponse.Success -> response.data.files.mapNotNull { it.ref.id }
            is ApiResponse.Error -> return ListRewrite.Failed(res.getString(R.string.files_could_not_read_the_list, response.error.message))
        }
        val newIds = transform(current)
        if (newIds == current) return ListRewrite.Updated
        if (newIds.isEmpty()) {
            return when (val response = lists.delete(list.id)) {
                is ApiResponse.Success -> ListRewrite.Deleted
                is ApiResponse.Error -> ListRewrite.Failed(res.getString(R.string.files_could_not_delete_the_list, response.error.message))
            }
        }

        val updateError = when (val response = lists.update(list.id, list.title, newIds)) {
            is ApiResponse.Success -> return ListRewrite.Updated
            is ApiResponse.Error -> response.error
        }
        // These say the request itself is the problem (or it never arrived), a rebuilt list would fail or be a copy
        val code = updateError.code
        if (ErrorCodes.isNetworkError(code) ||
            code in setOf(ErrorCodes.FORBIDDEN, ErrorCodes.AUTHENTICATION_REQUIRED, ErrorCodes.API_KEY_MISSING)
        ) {
            return ListRewrite.Failed(res.getString(R.string.files_could_not_change_the_list, updateError.message))
        }

        val newId = when (val created = lists.create(list.title, newIds)) {
            is ApiResponse.Success -> created.data
            is ApiResponse.Error -> return ListRewrite.Failed(res.getString(R.string.files_could_not_change_the_list, created.error.message))
        }
        return when (val deleted = lists.delete(list.id)) {
            is ApiResponse.Success -> ListRewrite.Replaced(newId)
            is ApiResponse.Error -> ListRewrite.Failed(
                res.getString(R.string.files_saved_as_a_new_list, deleted.error.message)
            )
        }
    }

    /** What to say of a list change that went as [message] says: why it didn't, or with it the new list's link. */
    private fun ListRewrite.outcome(message: () -> String): String = when (this) {
        is ListRewrite.Failed -> this.message
        is ListRewrite.Replaced -> message() + (
            provider().listShareUrl(newId)?.let { res.getString(R.string.files_the_list_has_a_new, it) }
                ?: res.getString(R.string.files_the_list_has_a_new_2, newId)
            )
        else -> message()
    }
}
