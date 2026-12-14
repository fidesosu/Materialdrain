package tools.senko.materialdrain.archive

import android.webkit.MimeTypeMap
import tools.senko.materialdrain.files.isArchiveName
import tools.senko.materialdrain.text.isTextFile

// Whether something in an archive is a file or a folder, where its listing doesn't say. Pixeldrain's doesn't for an empty
// folder: it's listed exactly like a file of no bytes, so only its name and what's beside it can tell them apart.

/** Files that are often empty, by name; the ones without an extension would pass for folders. */
private val EMPTY_FILE_NAMES = setOf(
    ".gitkeep", ".keep", ".gitignore", ".gitattributes", ".gitmodules", ".npmignore", ".dockerignore", ".nojekyll",
    ".nomedia", ".hidden", ".placeholder", ".empty", ".env", ".npmrc", ".editorconfig", ".bashrc", ".profile", ".htaccess",
    ".ds_store", ".hushlogin", ".lock", "__init__.py", "py.typed", "license", "licence", "copying", "notice", "readme",
    "changelog", "authors", "contributors", "todo", "version", "install", "makefile", "dockerfile", "vagrantfile", "gemfile",
    "procfile", "cname", "_success", "lock", "keep"
)

/** Folders whose names look like a hidden file or have what looks like an extension. */
private val FOLDER_NAMES = setOf(
    ".git", ".github", ".gitlab", ".svn", ".hg", ".vscode", ".idea", ".vs", ".gradle", ".kotlin", ".config", ".cache",
    ".local", ".ssh", ".gnupg", ".npm", ".yarn", ".cargo", ".android", ".venv", ".tox", ".next", ".nuxt", ".husky",
    ".circleci", ".devcontainer", ".claude", ".thumbnails", ".trash", "node_modules"
)

/** What folders are named with that only looks like an extension (macOS bundles, Python packages, Linux's conf.d). */
private val FOLDER_EXTENSIONS = setOf(
    "app", "framework", "xcframework", "bundle", "xcodeproj", "xcworkspace", "xcassets", "xcdatamodeld", "lproj", "imageset",
    "appiconset", "colorset", "playground", "photoslibrary", "egg-info", "dist-info", "d"
)

private val DIGITS = Regex("\\d+")

/** The extension of [name], "" for none; the dot a hidden file starts with doesn't make one. */
private fun extensionOf(name: String): String = name.trimStart('.').substringAfterLast('.', "").lowercase()

/** The pattern of a name with a number in it ("Season 02" → "season #"); null without one. */
private fun patternOf(name: String): String? = if (name.any { it.isDigit() }) name.lowercase().replace(DIGITS, "#") else null

/**
 * Whether an entry called [name] is an empty folder rather than an empty file, when it has no size and nothing in it: the
 * best guess from the name and from what's certain beside it ([files], which have a size, and [folders], which have
 * something in them). [isKnownExtension] says whether files are known by an extension.
 */
internal fun looksLikeFolder(
    name: String,
    files: Collection<String>,
    folders: Collection<String>,
    isKnownExtension: (String) -> Boolean
): Boolean {
    val lower = name.lowercase()
    if (lower in EMPTY_FILE_NAMES) return false
    val extension = extensionOf(name)
    if (lower in FOLDER_NAMES || extension in FOLDER_EXTENSIONS) return true
    // Like what's beside it, as long as that's all files or all folders
    if (extension.isNotEmpty()) {
        val likeFile = files.any { extensionOf(it) == extension }
        val likeFolder = folders.any { extensionOf(it) == extension }
        if (likeFile != likeFolder) return likeFolder
    }
    patternOf(name)?.let { pattern ->
        val likeFile = files.any { patternOf(it) == pattern }
        val likeFolder = folders.any { patternOf(it) == pattern }
        if (likeFile != likeFolder) return likeFolder
    }
    // A number isn't an extension: "v1.2" and "2026.12.14" are as likely a folder as any name
    return extension.isEmpty() || extension.all { it.isDigit() } || !isKnownExtension(extension)
}

/** Whether files are known by [extension], by Android or by the app itself. */
internal fun isKnownFileExtension(extension: String): Boolean =
    MimeTypeMap.getSingleton().hasExtension(extension) || isTextFile("file.$extension", null) || isArchiveName("file.$extension")
