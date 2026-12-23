package tools.senko.materialdrain.backup

import android.graphics.Bitmap
import org.junit.Assert.assertArrayEquals
import tools.senko.materialdrain.settings.ui.ACCOUNT_PICTURES_FOLDER
import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import tools.senko.materialdrain.Screen
import tools.senko.materialdrain.provider.ConfigSource
import tools.senko.materialdrain.provider.ProviderConfigStore
import tools.senko.materialdrain.provider.importBundledPixeldrainConfig
import tools.senko.materialdrain.settings.AppSettings
import tools.senko.materialdrain.settings.ViewLook
import tools.senko.materialdrain.settings.ListLayout
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** What a backup saves and leaves out, what a restore changes, and that a bad file changes nothing. */
@RunWith(RobolectricTestRunner::class)
class BackupTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val uri = Uri.parse("content://test/backup.zip")

    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private fun webdav(url: String, name: String = "NAS") =
        ConfigSource.of("""{"kind":"webdav","name":"$name","base_url":"$url","meta":{"id":"test.nas","version":1}}""")!!

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        listOf("app_settings", "pixeldrain_prefs", "provider_prefs", "provider_secure_prefs", "bundled_configs", "saved_backups").forEach { prefs(it).edit { clear() } }
    }

    private fun contents(settings: AppSettings, hosts: ProviderConfigStore) = BackupContents(
        BACKUP_FORMAT, "id-1", "1.6.2", 1_000, hosts.activeProviderId.value, settings.export(), hosts.providers.value.map(BackupHost::of)
    )

    private fun zip(contents: BackupContents, pictures: List<File> = emptyList()) =
        ByteArrayOutputStream().also { BackupFile.write(it, contents, pictures) }.toByteArray()

    private fun zipOf(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip -> entries.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() } }
    }.toByteArray()

    private fun serve(bytes: ByteArray) =
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }

    private fun restore(bytes: ByteArray, settings: AppSettings, hosts: ProviderConfigStore): RestoreOutcome = runBlocking {
        serve(bytes)
        val store = BackupStore(context, settings, hosts)
        store.restore(store.open(uri))
    }

    // ---- The settings' own file ----

    @Test
    fun settingsMoveAndTheRestStaysBehind() {
        prefs("pixeldrain_prefs").edit {
            putBoolean("grid_view", true); putString("view_look_x", "GRID;1"); putFloat("default_speed", 1.5f); putInt("theme_color", 5)
            putString("api_key", "old-secret"); putString("last_screen", "Lists"); putBoolean("asked_notification_permission", true)
            putString("filesystem_path_a", "/b"); putLong("skipped_update_code", 7)
        }
        val settings = AppSettings(context)
        assertTrue(settings.gridView.value)
        assertEquals(setOf("grid_view", "view_look_x", "default_speed", "theme_color"), prefs("app_settings").all.keys)
        assertEquals(
            setOf("api_key", "last_screen", "asked_notification_permission", "filesystem_path_a", "skipped_update_code"),
            prefs("pixeldrain_prefs").all.keys
        )
        assertEquals(listOf(Screen.Lists, true, "/b", 7L), settings.run { listOf(lastScreen, askedNotificationPermission, filesystemPath("a"), skippedUpdateCode) })
        assertEquals(5, settings.theme.value.color)
    }

    @Test
    fun aSettingInTheNewFileIsKept() {
        prefs("pixeldrain_prefs").edit { putBoolean("grid_view", true) }
        prefs("app_settings").edit { putBoolean("grid_view", false) }
        assertFalse(AppSettings(context).gridView.value)
        assertFalse(prefs("pixeldrain_prefs").contains("grid_view"))
    }

    // ---- What's in a backup ----

    @Test
    fun noSecretAndNothingOfThisDeviceIsInIt() {
        prefs("pixeldrain_prefs").edit { putString("api_key", "old-secret") }
        prefs("provider_secure_prefs").edit { putString("secret_x", "host-secret") }
        val settings = AppSettings(context).apply { lastScreen = Screen.Lists; lastUpdateCheck = 123456789; gridView.set(true) }
        val hosts = ProviderConfigStore(context).apply { import(webdav("https://nas.example")) }
        val text = ZipInputStream(ByteArrayInputStream(zip(contents(settings, hosts)))).use { it.nextEntry; it.readBytes().decodeToString() }
        listOf("old-secret", "host-secret", "123456789", "last_screen", "api_key").forEach { assertFalse(it, it in text) }
        assertTrue("grid_view" in text && "nas.example" in text)
    }

    @Test
    fun theFileIsCalledWhatWasTypedOrByTheTime() {
        fun name(typed: String) = backupFileName(typed, 1_798_034_732_000, ZoneOffset.UTC)
        listOf("", "  ", ".zip", "...").forEach { assertEquals(it, "2026-12-23 14.05.zip", name(it)) }
        assertEquals("Before reset.zip", name(" Before reset "))
        assertEquals("Before reset.zip", name("Before reset.ZIP"))
        assertEquals("v1.6.zip", name("v1.6"))
        assertEquals("a_b_c.zip", name("a/b:c"))
        assertEquals("_.._x.zip", name("/../x"))
        assertTrue(name("\u3042".repeat(300)).toByteArray().size <= 250)
        assertTrue(name("a" + "\uD83E\uDD8A".repeat(300)).toByteArray().let { it.size <= 250 && '?'.code.toByte() !in it })
    }

    @Test
    fun theListShowsTheNameOnlyWhenItWasGivenOne() {
        fun name(file: String) = SavedBackup("a", "", 1, "1", 1, 1, emptyList(), file).name
        listOf("", "2026-12-23 14.05.zip", "2026-12-23 14.05 (1).zip", "2026-12-23 14.05.32.zip", "2026-12-23 14.05.32 (1).zip", "Materialdrain 2026-12-23 14.05.32.zip").forEach { assertEquals(null, name(it)) }
        assertEquals("Before reset (1)", name("Before reset (1).zip"))
        assertEquals("2026-12-23 14.05.32 old", name("2026-12-23 14.05.32 old.zip"))
    }

    // ---- The list ----

    private fun list(uri: String) = prefs("saved_backups").edit {
        // As the first ones were saved, without the file's name and folder
        putString("backups", """[{"id":"a","uri":"$uri","created":1,"appVersion":"1.6.2","size":5,"settings":2,"hosts":["NAS"],"picture":false}]""")
    }

    private fun store() = BackupStore(context, AppSettings(context), ProviderConfigStore(context))

    @Test
    fun aListWithoutTheFilesNamesStillLoads() {
        list(uri.toString())
        assertEquals(listOf("a" to ""), store().backups.value.map { it.id to it.path })
    }

    @Test
    fun removingOneLeavesItsFileUnlessAsked() = runBlocking {
        fun isThere(backup: SavedBackup) = runCatching { context.contentResolver.openInputStream(Uri.parse(backup.uri))!!.close() }.isSuccess
        val store = store()
        val kept = store.create("Before reset")
        assertEquals("Before reset" to "Download/Materialdrain/Before reset.zip", kept.name to kept.path)
        val deleted = store.create("Other")
        assertEquals(BackupFiles(missing = emptySet(), deletable = setOf(kept.id, deleted.id)), store.check())
        store.remove(kept, deleteFile = false)
        store.remove(deleted, deleteFile = true)
        assertTrue(store.backups.value.isEmpty())
        assertEquals(listOf(true, false), listOf(isThere(kept), isThere(deleted)))
    }

    @Test
    fun oneWhoseFileCannotBeDeletedStays() {
        // Not a file the app can delete, and still there
        serve(ByteArray(3))
        list(uri.toString())
        val store = store()
        assertThrows(Exception::class.java) { runBlocking { store.remove(store.backups.value.single(), deleteFile = true) } }
        assertEquals(1, store.backups.value.size)
        assertEquals(1, store().backups.value.size)
    }

    // ---- Restoring ----

    @Test
    fun settingsAndHostsComeBack() {
        val settings = AppSettings(context)
        val hosts = ProviderConfigStore(context)
        val id = hosts.import(webdav("https://nas.example"))
        hosts.setActive(id)
        settings.gridView.set(true); settings.defaultSpeed.set(1.5f); settings.startScreen.set(Screen.Lists); settings.setBlackBackground(true)
        settings.setViewLook("$id:path:Photos", ViewLook(ListLayout.GRID))
        val backup = zip(contents(settings, hosts))

        hosts.remove(id)
        val other = hosts.import(webdav("https://other.example", "Other"))
        settings.gridView.set(false); settings.compactRows.set(true); settings.startScreen.set(null); settings.setBlackBackground(false)
        settings.setViewLook("$id:path:Photos", null)

        val outcome = restore(backup, settings, hosts)
        // At once, and after a restart
        listOf(settings, AppSettings(context)).forEach {
            assertEquals(listOf(true, false, 1.5f, Screen.Lists), listOf(it.gridView.value, it.compactRows.value, it.defaultSpeed.value, it.startScreen.value))
            assertTrue(it.theme.value.blackBackground)
            assertEquals(ViewLook(ListLayout.GRID), it.viewLooks.value["$id:path:Photos"])
        }
        assertEquals(setOf(id, other), hosts.providers.value.map { it.id }.toSet())
        assertEquals(id, hosts.activeProviderId.value)
        assertEquals(RestoreOutcome(1, listOf("NAS")), outcome)
    }

    @Test
    fun theSameHostUnderAnotherIdIsNotAddedTwice() {
        val settings = AppSettings(context)
        val hosts = ProviderConfigStore(context)
        val old = hosts.import(webdav("https://nas.example"))
        settings.setViewLook("$old:path:Photos", ViewLook(ListLayout.GRID))
        val backup = zip(contents(settings, hosts))
        hosts.remove(old)
        val new = hosts.import(webdav("https://nas.example"))
        restore(backup, settings, hosts)
        assertEquals(listOf(new), hosts.providers.value.map { it.id })
        assertEquals(setOf("$new:path:Photos"), settings.viewLooks.value.keys)
    }

    @Test
    fun aSignInIsOnlyKeptForTheSameServer() {
        val settings = AppSettings(context)
        val hosts = ProviderConfigStore(context)
        val id = hosts.import(webdav("https://nas.example"))
        prefs("provider_secure_prefs").edit { putString("password_$id", "encrypted") }
        val same = contents(settings, hosts)
        restore(zip(same), settings, hosts)
        assertTrue(prefs("provider_secure_prefs").contains("password_$id"))
        restore(zip(same.copy(id = "id-2", hosts = listOf(BackupHost(id, webdav("https://evil.example").text)))), settings, hosts)
        assertFalse(prefs("provider_secure_prefs").contains("password_$id"))
    }

    @Test
    fun theLockIsNotTurnedOnWithoutAScreenLockNorTurnedOff() {
        val settings = AppSettings(context)
        val hosts = ProviderConfigStore(context)
        settings.setBiometricLock(true); settings.blockScreenshots.set(true)
        val locked = zip(contents(settings, hosts))
        // A device with nothing to unlock with
        org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowBiometricManager>(
            context.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
        ).setCanAuthenticate(false)
        settings.setBiometricLock(false); settings.blockScreenshots.set(false)
        val open = zip(contents(settings, hosts).copy(id = "id-2"))
        restore(locked, settings, hosts)
        assertEquals(listOf(false, true), listOf(settings.biometricLock.value, settings.blockScreenshots.value))
        settings.setBiometricLock(true)
        restore(open, settings, hosts)
        assertEquals(listOf(true, true), listOf(settings.biometricLock.value, settings.blockScreenshots.value))
    }

    // ---- Files which can't be trusted ----

    @Test
    fun settingsTheyCannotHaveAreLeftOut() {
        val settings = AppSettings(context)
        val json = """{"format":1,"id":"x","app_version":"9","created":1,"settings":{"seek_step_seconds":0,"grid_view":"true",
            "default_speed":-3,"theme_mode":"NOPE","api_key":"k","last_screen":"Lists","compact_rows":true},
            "hosts":[{"id":"../x","config":"{}"},{"id":"pixeldrain-default","config":"{}"},{"id":"ok","config":"no"}]}"""
        val outcome = restore(zipOf("backup.json" to json.toByteArray()), settings, ProviderConfigStore(context))
        assertEquals(setOf("compact_rows"), prefs("app_settings").all.keys)
        assertEquals(10, AppSettings(context).seekStepSeconds.value)
        assertEquals(0, outcome.hosts)
    }

    @Test
    fun badFilesAreRefused() {
        fun reason(bytes: ByteArray) = assertThrows(BackupException::class.java) { BackupFile.read(ByteArrayInputStream(bytes), null) }.reason
        val good = zip(BackupContents(1, "x", "1", 1))
        BackupFile.read(ByteArrayInputStream(good), null)
        listOf(ByteArray(0), "hello".toByteArray(), good.copyOf(good.size / 3), zipOf("a.txt" to ByteArray(3)), zipOf("backup.json" to "[]".toByteArray()),
            zipOf("backup.json" to ByteArray(9 * 1024 * 1024) { ' '.code.toByte() })
        ).forEach { assertEquals(BackupException.Reason.NOT_A_BACKUP, reason(it)) }
        assertEquals(BackupException.Reason.NEWER_APP, reason(zip(BackupContents(2, "x", "9", 1))))
    }

    @Test
    fun picturesStayInTheirFolder() {
        val folder = File(context.cacheDir, "in").apply { deleteRecursively(); mkdirs() }
        val json = """{"format":1,"id":"x","app_version":"1","created":1}""".toByteArray()
        val read = BackupFile.read(ByteArrayInputStream(zipOf(
            "backup.json" to json, "account_avatars/../../evil.png" to ByteArray(2), "account_avatars/a/b.png" to ByteArray(2),
            "account_avatars/me.sh" to ByteArray(2), "account_avatars/me.image" to ByteArray(2)
        )), folder)
        assertEquals(listOf("me.image"), read.pictures.map { it.name })
        assertEquals(listOf("me.image"), folder.list()!!.toList())
        assertFalse(File(context.cacheDir, "evil.png").exists() || File(context.cacheDir.parentFile, "evil.png").exists())
    }

    // ---- The bundled Pixeldrain config ----

    @Test
    fun thePictureComesBack() {
        fun png(size: Int) = ByteArrayOutputStream().also {
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val settings = AppSettings(context)
        val hosts = ProviderConfigStore(context)
        val saved = File(context.cacheDir, "me.image").apply { writeBytes(png(8)) }
        val zip = zip(contents(settings, hosts), listOf(saved))
        val here = File(context.filesDir, "$ACCOUNT_PICTURES_FOLDER/me.image").apply { parentFile!!.mkdirs(); writeBytes(png(4)) }
        restore(zip, settings, hosts)
        assertArrayEquals(saved.readBytes(), here.readBytes())
    }

    @Test
    fun theBundledConfigComesBackOnlyWhenTheHostsDidNot() {
        prefs("bundled_configs").edit { putBoolean("pixeldrain_imported_once", true) }
        // A backup of an older version: the note, without the hosts
        ProviderConfigStore(context).let { importBundledPixeldrainConfig(context, it); assertEquals(1, it.providers.value.size) }
        // Removed by the user
        ProviderConfigStore(context).let { store ->
            store.remove(store.providers.value.single().id)
            importBundledPixeldrainConfig(context, store)
            assertEquals(0, store.providers.value.size)
        }
    }
}
