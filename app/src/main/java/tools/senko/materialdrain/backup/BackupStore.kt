package tools.senko.materialdrain.backup

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.os.Process
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import tools.senko.materialdrain.download.DOWNLOAD_SUBFOLDER
import tools.senko.materialdrain.download.validFileName
import tools.senko.materialdrain.provider.PIXELDRAIN_PROVIDER_ID
import tools.senko.materialdrain.provider.ProviderConfigStore
import tools.senko.materialdrain.provider.StoredProvider
import tools.senko.materialdrain.provider.api.GenericRestConfig
import tools.senko.materialdrain.provider.api.allowsAccountFallback
import tools.senko.materialdrain.provider.hostTypeOf
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.settings.ui.ACCOUNT_PICTURES_FOLDER
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** The list of backups; not backed up itself, its files are this device's (see res/xml/backup_rules.xml). */
private const val PREFS_NAME = "saved_backups"
private const val LIST_KEY = "backups"

/** With dots in the time: a file's name can't have colons. */
private val NAME_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm", Locale.US)

private const val EXTENSION = ".zip"

/** Three bytes a character at most (an emoji's two have four), so with a number and the extension it fits in a file's name (255). */
private const val MAX_NAME_LENGTH = 80

/** The names backups get by themselves, with the number Android puts after one that's taken; older ones have the seconds, and the app's name first. */
private val TIME_NAME = Regex("""(Materialdrain )?\d{4}-\d\d-\d\d \d\d\.\d\d(\.\d\d)?( \(\d+\))?""")

/** What a backup made at [time] is called when the user doesn't name it: "2026-12-23 14.05". */
internal fun backupTimeName(time: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    NAME_TIME.format(Instant.ofEpochMilli(time).atZone(zone))

/** The name of the file of a backup made at [created] and called [name] by the user, or by its time when that's empty. */
internal fun backupFileName(name: String, created: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val typed = name.trim().let { if (it.endsWith(EXTENSION, ignoreCase = true)) it.dropLast(EXTENSION.length) else it }
    val own = validFileName(typed).take(MAX_NAME_LENGTH).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
    // Dots at the start would hide the file
    return own.trim { it == '.' || it.isWhitespace() }.ifEmpty { backupTimeName(created, zone) } + EXTENSION
}

/**
 * A backup in the list: where its file is, and what the list shows of it without reading it again. [file] is the file's
 * name and [folder] the folder it's in, empty where that isn't known (a file the user picked can be anywhere).
 */
@Serializable
data class SavedBackup(
    val id: String,
    val uri: String,
    val created: Long,
    val appVersion: String,
    val size: Long,
    val settings: Int,
    val hosts: List<String>,
    val file: String = "",
    val folder: String = ""
) {
    /** What the user called it (or its file); null when it's only called by its time. */
    val name: String? get() = file.removeSuffix(EXTENSION).takeUnless { it.isEmpty() || TIME_NAME.matches(it) }

    val path: String get() = if (folder.isEmpty()) file else "$folder/$file"
}

/** The backups whose files are gone, and those whose files the app can delete, by their ids. */
data class BackupFiles(val missing: Set<String>, val deletable: Set<String>)

/** Asked for one by one: an app can give a file to read only. */
private val PERMISSIONS = listOf(Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

/** What a restore did: how many hosts the backup had, and the names of those which need signing in again. */
data class RestoreOutcome(val hosts: Int, val signInAgain: List<String>)

/**
 * The backups the user makes in Settings, Backups, for this device or another: the settings, the hosts and the account's
 * picture in a zip in Download/Materialdrain, which needs no permission. Android's own backup (see
 * res/xml/backup_rules.xml) saves the same. The sign-ins are in neither: they're encrypted with a key which never leaves
 * the device.
 *
 * The app only keeps a list of them. Taking one off it leaves the file alone, unless the user wants that deleted too.
 */
class BackupStore(
    private val application: Application,
    private val settings: AppSettings,
    private val configStore: ProviderConfigStore
) {
    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val resolver = application.contentResolver
    private val json = Json { ignoreUnknownKeys = true }
    private val pictures = File(application.filesDir, ACCOUNT_PICTURES_FOLDER)
    private val restoring = Mutex()

    private val _backups = MutableStateFlow(load())
    /** Newest first. */
    val backups: StateFlow<List<SavedBackup>> = _backups.asStateFlow()

    private fun load(): List<SavedBackup> =
        prefs.getString(LIST_KEY, null)?.let { runCatching { json.decodeFromString(ListSerializer(SavedBackup.serializer()), it) }.getOrNull() }.orEmpty()

    @Synchronized
    private fun change(change: (List<SavedBackup>) -> List<SavedBackup>) {
        val changed = change(_backups.value).sortedByDescending { it.created }
        prefs.edit { putString(LIST_KEY, json.encodeToString(ListSerializer(SavedBackup.serializer()), changed)) }
        _backups.value = changed
    }

    /**
     * The settings, the hosts and the account's picture as they are now, in a new file called [name], or by the time when
     * that's empty. Android puts a number after a name that's taken. Throws when it can't be written.
     */
    suspend fun create(name: String = "", now: Long = System.currentTimeMillis()): SavedBackup = withContext(Dispatchers.IO) {
        val contents = BackupContents(
            format = BACKUP_FORMAT,
            id = UUID.randomUUID().toString(),
            appVersion = application.packageManager.getPackageInfo(application.packageName, 0).versionName.orEmpty(),
            created = now,
            activeHost = configStore.activeProviderId.value,
            settings = settings.export(),
            hosts = configStore.providers.value.map(BackupHost::of)
        )
        val files = pictures.listFiles().orEmpty().toList()
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, backupFileName(name, now))
            put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOAD_SUBFOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw IOException("No entry in Downloads")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("Can't write to $uri")
            output.use { BackupFile.write(it, contents, files) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        val saved = saved(uri, ReadBackup(contents, configStore.providers.value, files))
        change { it + saved }
        saved
    }

    /** Puts the backup in the file the user picked in the list. Throws [BackupException] when it isn't one. */
    suspend fun open(uri: Uri): SavedBackup = withContext(Dispatchers.IO) {
        val saved = saved(uri, input(uri).use { BackupFile.read(it, folder = null) })
        // Kept across restarts where the app the file is from allows it; elsewhere it has to be picked again then
        // (to write only to delete it when asked to, which not every app allows)
        PERMISSIONS.forEach { runCatching { resolver.takePersistableUriPermission(uri, it) } }
        // One that's in the list already keeps its own file, unless that's gone
        val known = _backups.value.firstOrNull { it.id == saved.id }
        if (known != null && known.uri != saved.uri && isThere(known)) {
            release(uri)
            return@withContext known
        }
        change { list -> list.filterNot { it.id == saved.id } + saved }
        saved
    }

    /** Takes [backup] off the list, and with [deleteFile] deletes its file first; throws, and keeps it, when that fails. */
    suspend fun remove(backup: SavedBackup, deleteFile: Boolean) = withContext(Dispatchers.IO) {
        val uri = Uri.parse(backup.uri)
        if (deleteFile) {
            val deleted = if (isOwn(uri)) resolver.delete(uri, null, null) > 0 else DocumentsContract.deleteDocument(resolver, uri)
            if (!deleted && isThere(backup)) throw IOException("Can't delete $uri")
        }
        change { list -> list.filterNot { it.id == backup.id } }
        release(uri)
    }

    /** Looks at the files of the list: which are there and can be deleted, and what they're called now. */
    suspend fun check(): BackupFiles = withContext(Dispatchers.IO) {
        val (there, missing) = _backups.value.partition { isThere(it) }
        val now = there.associate { it.id to located(it) }
        if (there.any { now[it.id] != it }) change { list -> list.map { now[it.id] ?: it } }
        BackupFiles(missing.map { it.id }.toSet(), there.filter { canDelete(Uri.parse(it.uri)) }.map { it.id }.toSet())
    }

    /** The files the app made are entries of MediaStore, which it may delete; any other was picked by the user. */
    private fun isOwn(uri: Uri) = uri.authority == MediaStore.AUTHORITY

    private fun canDelete(uri: Uri): Boolean {
        if (isOwn(uri)) return true
        val mayWrite = application.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (mayWrite != PackageManager.PERMISSION_GRANTED || !DocumentsContract.isDocumentUri(application, uri)) return false
        val flags = column(uri, DocumentsContract.Document.COLUMN_FLAGS)?.toIntOrNull() ?: 0
        return flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0
    }

    /** [backup] with the name and folder its file has now, or as it was when they can't be told. */
    private fun located(backup: SavedBackup): SavedBackup {
        val uri = Uri.parse(backup.uri)
        return backup.copy(
            file = column(uri, OpenableColumns.DISPLAY_NAME) ?: backup.file,
            folder = if (isOwn(uri)) column(uri, MediaStore.MediaColumns.RELATIVE_PATH)?.trim('/') ?: backup.folder else ""
        )
    }

    private fun column(uri: Uri, name: String): String? = runCatching {
        resolver.query(uri, arrayOf(name), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    /** Whether the file of [backup] can still be read: it can be deleted or moved outside the app. */
    private suspend fun isThere(backup: SavedBackup): Boolean = withContext(Dispatchers.IO) {
        runCatching { input(Uri.parse(backup.uri)).close() }.isSuccess
    }

    /**
     * Brings the app back to [backup]: its settings replace the ones here, its hosts and picture are added or replace the
     * same ones (see AppSettings.restore and ProviderConfigStore.restore). The whole file is read and checked first, so one
     * that can't be read changes nothing.
     */
    suspend fun restore(backup: SavedBackup): RestoreOutcome = restoring.withLock {
        withContext(Dispatchers.IO) {
            val folder = File(application.cacheDir, "backup_restore")
            folder.deleteRecursively()
            folder.mkdirs()
            try {
                val read = input(Uri.parse(backup.uri)).use { BackupFile.read(it, folder) }
                restorePictures(read.pictures)
                val ids = configStore.restore(read.hosts)
                settings.restore(read.contents.settings.mapKeys { (key, _) -> withHostIds(key, ids) })
                val active = read.contents.activeHost?.let { if (it == PIXELDRAIN_PROVIDER_ID) it else ids[it] }
                if (active != null) configStore.setActive(active)
                RestoreOutcome(read.hosts.size, ids.values.mapNotNull(configStore::get).filter(::needsSignIn).map { it.config.name })
            } finally {
                folder.deleteRecursively()
            }
        }
    }

    /** A folder's own look is kept by its host's id, which can be another one here (see ProviderConfigStore.restore). */
    private fun withHostIds(key: String, ids: Map<String, String>): String =
        ids.entries.firstOrNull { (old, new) -> old != new && old in key }?.let { (old, new) -> key.replace(old, new) } ?: key

    private fun needsSignIn(host: StoredProvider): Boolean {
        if (!hostTypeOf(host.config).needsSignIn) return false
        // Works with the account's own sign-in
        if ((host.config as? GenericRestConfig)?.let(::allowsAccountFallback) == true) return false
        val own = configStore.credentials(host.id)
        return own.apiKey.isBlank() && own.loginToken == null && !own.hasPassword
    }

    /** Replaces the pictures of the accounts the backup has one of. One that isn't a picture is left out. */
    private fun restorePictures(files: List<File>) {
        files.groupBy { it.nameWithoutExtension }.forEach { (account, own) ->
            if (own.none { it.extension != "crop" && isPicture(it) }) return@forEach
            pictures.mkdirs()
            pictures.listFiles().orEmpty().filter { it.nameWithoutExtension == account }.forEach { it.delete() }
            own.filter { it.extension == "crop" || isPicture(it) }.forEach { it.copyTo(File(pictures, it.name), overwrite = true) }
        }
    }

    private fun isPicture(file: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    private fun input(uri: Uri) = resolver.openInputStream(uri) ?: throw IOException("Can't open $uri")

    private fun release(uri: Uri) {
        // Only what the user picked has a permission to give back
        PERMISSIONS.forEach { runCatching { resolver.releasePersistableUriPermission(uri, it) } }
    }

    private fun saved(uri: Uri, read: ReadBackup) = SavedBackup(
        id = read.contents.id,
        uri = uri.toString(),
        created = read.contents.created,
        appVersion = read.contents.appVersion.take(40),
        size = column(uri, OpenableColumns.SIZE)?.toLongOrNull() ?: 0L,
        settings = read.contents.settings.size,
        hosts = read.hosts.map { it.config.name }
    ).let(::located)
}
