package tools.senko.materialdrain.backup

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import tools.senko.materialdrain.provider.ConfigSource
import tools.senko.materialdrain.provider.PIXELDRAIN_PROVIDER_ID
import tools.senko.materialdrain.provider.StoredProvider
import tools.senko.materialdrain.provider.api.ProviderConfigCodec
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The version of what's in a backup; a file with a higher one is from a newer app and isn't read. */
internal const val BACKUP_FORMAT = 1

private const val CONTENTS_ENTRY = "backup.json"
private const val PICTURES_FOLDER = "account_avatars/"

// More than any real backup has: a file that goes over one of these isn't read further
private const val MAX_CONTENTS_BYTES = 8L * 1024 * 1024
private const val MAX_PICTURE_BYTES = 24L * 1024 * 1024
private const val MAX_PICTURES_BYTES = 128L * 1024 * 1024
private const val MAX_ENTRIES = 200
private const val MAX_HOSTS = 500

/** The names of the pictures' files (see AccountAvatarStore): an account's id, and never a path. */
private val PICTURE_NAME = Regex("[A-Za-z0-9-]{1,64}\\.(image|crop|png)")
private val HOST_ID = Regex("[A-Za-z0-9-]{1,64}")

/** What's in a backup besides the pictures, as its backup.json. Never a password, session or API key. */
@Serializable
internal data class BackupContents(
    val format: Int,
    /** Told apart by this, so the same file opened twice is one backup in the list. */
    val id: String,
    @SerialName("app_version") val appVersion: String,
    /** In milliseconds since 1970. */
    val created: Long,
    @SerialName("active_host") val activeHost: String? = null,
    val settings: Map<String, JsonPrimitive> = emptyMap(),
    val hosts: List<BackupHost> = emptyList()
)

@Serializable
internal data class BackupHost(
    val id: String,
    val config: String,
    val upstream: String? = null,
    @SerialName("auto_update") val autoUpdate: Boolean = false,
    @SerialName("keep_auto_update_when_edited") val keepAutoUpdateWhenEdited: Boolean = false
) {
    /** Null when it isn't a host this version of the app can use. */
    fun toStored(): StoredProvider? {
        if (!HOST_ID.matches(id) || id == PIXELDRAIN_PROVIDER_ID) return null
        val source = ConfigSource.of(config) ?: return null
        return StoredProvider(
            id = id,
            config = source.config,
            text = source.text,
            upstream = upstream?.let(ProviderConfigCodec::decode),
            autoUpdate = autoUpdate,
            keepAutoUpdateWhenEdited = keepAutoUpdateWhenEdited
        )
    }

    companion object {
        fun of(stored: StoredProvider) = BackupHost(
            id = stored.id,
            config = stored.text,
            upstream = stored.upstream?.let(ProviderConfigCodec::encode),
            autoUpdate = stored.autoUpdate,
            keepAutoUpdateWhenEdited = stored.keepAutoUpdateWhenEdited
        )
    }
}

/** A backup which was read and checked: its [contents], the [hosts] in it which can be used, and its [pictures]. */
internal class ReadBackup(val contents: BackupContents, val hosts: List<StoredProvider>, val pictures: List<File>)

/** Why a file isn't a backup that can be restored. */
internal class BackupException(val reason: Reason) : IOException(reason.name) {
    enum class Reason { NOT_A_BACKUP, NEWER_APP }
}

/** Writes and reads a backup: a zip with a backup.json, and the account's pictures in a folder. */
internal object BackupFile {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun write(output: OutputStream, contents: BackupContents, pictures: List<File>) {
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(CONTENTS_ENTRY))
            zip.write(json.encodeToString(BackupContents.serializer(), contents).toByteArray())
            zip.closeEntry()
            pictures.filter { PICTURE_NAME.matches(it.name) }.forEach { picture ->
                zip.putNextEntry(ZipEntry(PICTURES_FOLDER + picture.name))
                picture.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /**
     * Reads a backup, which can be any file someone picked: nothing in it is trusted. Its pictures are put in [folder]
     * (left out without one). Throws [BackupException] when it isn't a backup this version can restore.
     */
    fun read(input: InputStream, folder: File?): ReadBackup {
        var contents: BackupContents? = null
        val pictures = LinkedHashMap<String, File>()
        try {
            ZipInputStream(input).use { zip ->
                var entries = 0
                var picturesRoom = MAX_PICTURES_BYTES
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++entries > MAX_ENTRIES) throw notABackup()
                    val picture = entry.name.removePrefix(PICTURES_FOLDER).takeIf { entry.name.startsWith(PICTURES_FOLDER) && PICTURE_NAME.matches(it) }
                    when {
                        entry.name == CONTENTS_ENTRY && contents == null -> {
                            val bytes = ByteArrayOutputStream().also { copyAtMost(zip, it, MAX_CONTENTS_BYTES) }.toByteArray()
                            contents = json.decodeFromString(BackupContents.serializer(), bytes.decodeToString())
                        }
                        picture != null -> {
                            val file = File(folder ?: File(""), picture)
                            val written = if (folder == null) copyAtMost(zip, null, minOf(MAX_PICTURE_BYTES, picturesRoom))
                            else file.outputStream().use { copyAtMost(zip, it, minOf(MAX_PICTURE_BYTES, picturesRoom)) }
                            picturesRoom -= written
                            pictures[picture] = file
                        }
                        // Anything else is skipped, but still unpacked by the zip's reader: counted with the rest
                        else -> picturesRoom -= copyAtMost(zip, null, picturesRoom)
                    }
                }
            }
        } catch (e: BackupException) {
            throw e
        } catch (_: Exception) {
            // A broken zip, or a backup.json which isn't one
            throw notABackup()
        }
        val read = contents ?: throw notABackup()
        if (read.format > BACKUP_FORMAT) throw BackupException(BackupException.Reason.NEWER_APP)
        if (read.format < 1 || read.hosts.size > MAX_HOSTS || !HOST_ID.matches(read.id)) throw notABackup()
        return ReadBackup(read, read.hosts.mapNotNull { it.toStored() }.distinctBy { it.id }, pictures.values.toList())
    }

    private fun notABackup() = BackupException(BackupException.Reason.NOT_A_BACKUP)

    /** Copies the entry to [output] (or nowhere), and gives up when it's over [limit] bytes: a small zip can unpack to anything. */
    private fun copyAtMost(input: InputStream, output: OutputStream?, limit: Long): Long {
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return total
            total += count
            if (total > limit) throw notABackup()
            output?.write(buffer, 0, count)
        }
    }
}
