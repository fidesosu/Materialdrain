package tools.senko.materialdrain.provider.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Something inside an archive, at [path] from the archive's top ("test/folder1"). [isDirectory] is null where the host
 * doesn't say whether it's a file or a folder.
 */
data class ArchiveEntry(val path: String, val isDirectory: Boolean?, val size: Long?)

/** A file inside an archive: the archive on the host (as [ArchiveOps] reached it), and the file's path within it. */
data class ArchiveEntryDetails(val archive: StorageRef, val entryPath: String) : RichDetails

/**
 * Reads a `?zip_info` answer. Its shape: the root object has "children", an object which maps each entry's name to
 * its own object. A folder's object has "children" as well, a file's object only has its "size". An empty folder is written
 * without them too, with a size of 0: just like an empty file, so which of the two it is isn't known. An answer which
 * couldn't read the archive has "success": false, with "value" and "message".
 */
object ZipInfo {

    /** Everything in the archive, each folder before what's in it. */
    fun entries(json: String): ApiResponse<List<ArchiveEntry>> {
        val root = try {
            Json.parseToJsonElement(json).jsonObject
        } catch (_: Exception) {
            return ApiResponse.Error(ProviderError("bad_response", "The archive couldn't be read."))
        }
        if (root["success"]?.jsonPrimitive?.booleanOrNull == false) {
            val code = root["value"]?.jsonPrimitive?.contentOrNull ?: "archive_error"
            // Pixeldrain says "This file is not a valid zip file" for a password-protected one as well
            val message = if (code == "invalid_zip_file") {
                "This archive is either not valid or has a password."
            } else {
                root["message"]?.jsonPrimitive?.contentOrNull ?: "The archive couldn't be read."
            }
            return ApiResponse.Error(ProviderError(code, message))
        }

        val entries = ArrayList<ArchiveEntry>()
        val folders = ArrayDeque<Pair<String, JsonObject>>()
        (root["children"] as? JsonObject)?.let { folders += "" to it }
        while (folders.isNotEmpty()) {
            val (prefix, children) = folders.removeFirst()
            for ((name, value) in children) {
                val node = value as? JsonObject
                val path = prefix + name
                val inside = node?.get("children") as? JsonObject
                val size = (node?.get("size") as? JsonPrimitive)?.longOrNull
                entries += ArchiveEntry(
                    path = path,
                    isDirectory = when {
                        node?.containsKey("children") == true -> true
                        (size ?: 0L) > 0L -> false
                        else -> null
                    },
                    size = size
                )
                inside?.let { folders += "$path/" to it }
            }
        }
        return ApiResponse.Success(entries)
    }
}
