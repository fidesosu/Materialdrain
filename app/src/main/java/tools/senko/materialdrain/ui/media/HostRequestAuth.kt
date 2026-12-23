package tools.senko.materialdrain.ui.media

import androidx.compose.runtime.getValue
import tools.senko.materialdrain.AppContainer

/**
 * The headers the active host needs for one of its URLs, installed by [AppContainer]. Images, thumbnails and media
 * requests all ask it, so the login of whichever host is active reaches them.
 */
object HostRequestAuth {
    @Volatile
    var headersFor: (url: String) -> Map<String, String> = { emptyMap() }

    /** The app's HTTP client, for what reads files outside the players (see HttpMediaDataSource). */
    @Volatile
    var client: okhttp3.OkHttpClient? = null
}
