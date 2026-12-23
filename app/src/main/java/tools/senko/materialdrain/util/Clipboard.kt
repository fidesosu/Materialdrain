package tools.senko.materialdrain.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/** Copies [text]; [label] is what the system calls it, e.g. in its own message about it. */
fun copyToClipboard(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
}
