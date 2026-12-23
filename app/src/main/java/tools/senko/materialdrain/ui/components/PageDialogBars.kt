package tools.senko.materialdrain.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * The bars over a full screen dialog which is a page of the app, in its theme: dark icons on a light page, light ones on
 * a dark one. A dialog's window has light ones otherwise, which can't be seen on a light page. Called inside the dialog's
 * content. For one that's always dark, see DarkDialogBars.
 */
@Composable
internal fun PageDialogBars() {
    val view = LocalView.current
    val lightPage = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    SideEffect {
        (view.parent as? DialogWindowProvider)?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = lightPage
                isAppearanceLightNavigationBars = lightPage
            }
        }
    }
}
