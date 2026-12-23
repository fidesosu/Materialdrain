package tools.senko.materialdrain.filesystem

import tools.senko.materialdrain.provider.api.ErrorCodes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import tools.senko.materialdrain.provider.api.ApiResponse
import tools.senko.materialdrain.provider.api.ProviderError
import tools.senko.materialdrain.provider.api.ProviderLog
import tools.senko.materialdrain.R
import android.content.res.Resources

/**
 * Runs one change on the host (delete, rename, move, new folder). Never throws but for a cancel: a failure of the host
 * or the network is an error result, so it's reported, and in a batch the next items still go, instead of the app
 * crashing on it.
 */
internal suspend fun changing(res: Resources, operation: suspend () -> ApiResponse<Unit>): ApiResponse<Unit> =
    try {
        operation()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        ProviderLog.e("Filesystem", "a change failed: ${e.message}", e)
        ApiResponse.Error(ProviderError(ErrorCodes.NETWORK_ERROR, e.message ?: res.getString(R.string.files_the_host_couldn_t_be)))
    }

/** What went wrong in a folder, in words the user knows where the host's code says it. */
internal fun ProviderError.filesystemText(res: Resources): String {
    val hint = when (code) {
        "node_already_exists", ErrorCodes.ALREADY_EXISTS -> res.getString(R.string.filesystem_an_item_with_this_name)
        ErrorCodes.DIRECTORY_NOT_EMPTY -> res.getString(R.string.filesystem_the_folder_is_not_empty)
        "permission_denied", ErrorCodes.ACCESS_DENIED -> res.getString(R.string.filesystem_you_don_t_have_permission)
        "path_not_found", ErrorCodes.NOT_FOUND -> res.getString(R.string.filesystem_the_path_does_not_exist)
        "cannot_modify_root_dir" -> res.getString(R.string.filesystem_the_root_folder_can_t)
        "circular_dependency" -> res.getString(R.string.filesystem_a_folder_can_t_be)
        ErrorCodes.AUTHENTICATION_REQUIRED -> res.getString(R.string.filesystem_log_in_or_check_your)
        "user_out_of_space" -> res.getString(R.string.filesystem_your_account_has_run_out)
        "list_file_not_found" -> res.getString(R.string.filesystem_one_of_the_file_ids)
        else -> null
    }
    return hint ?: message.ifBlank { res.getString(R.string.filesystem_unknown_error) }
}

/** The path of [name] in the folder [dir], "" for the top. */
internal fun joinPath(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"
