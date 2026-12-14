@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package tools.senko.materialdrain.settings.ui.configeditor

import tools.senko.materialdrain.ui.theme.AppShapes
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.ArrowBack
import tools.senko.materialdrain.ui.icons.filled.Add
import tools.senko.materialdrain.ui.icons.filled.Close
import tools.senko.materialdrain.ui.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import tools.senko.materialdrain.provider.api.ProviderConfigCodec
import tools.senko.materialdrain.ui.LocalReduceMotion
import tools.senko.materialdrain.ui.components.PAGE_TRANSITION_MS
import tools.senko.materialdrain.ui.components.PageDialogBars
import tools.senko.materialdrain.ui.components.pageTransition
import tools.senko.materialdrain.ui.preview.PreviewTheme
import tools.senko.materialdrain.ui.preview.ScreenPreviews
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R
import androidx.annotation.StringRes

/** The two ways of editing a config: field by field, or its text. */
private enum class EditorMode(@StringRes val labelRes: Int) { FORM(R.string.settings_form), JSON(R.string.settings_json) }

/** [this] with [key] set to [value], or left out when it's null; a key that's already there keeps its place. */
internal fun JsonObject.with(key: String, value: JsonElement?): JsonObject =
    JsonObject(LinkedHashMap(this).apply { if (value == null) remove(key) else put(key, value) })

/** The object at [path] in [this], an empty one when it isn't there (yet). */
internal fun JsonObject.at(path: List<String>): JsonObject =
    path.fold(this) { obj, key -> obj[key] as? JsonObject ?: JsonObject(emptyMap()) }

/** What's at [path] in [this], null when it's left out. */
internal fun JsonObject.valueAt(path: List<String>): JsonElement? = at(path.dropLast(1))[path.last()]?.takeUnless { it is JsonNull }

/** [this] with what's at [path] set to [value] (left out when null), making the objects on the way when they aren't there. */
internal fun JsonObject.withAt(path: List<String>, value: JsonElement?): JsonObject {
    val key = path.first()
    return with(key, if (path.size == 1) value else at(listOf(key)).withAt(path.drop(1), value))
}

internal val lenientJson = Json { isLenient = true }

/** From this width on, the first page stays on the left and the open page is shown next to it. */
private val TwoPaneMinWidth = 840.dp
/** How wide the first page is next to the open one. */
private val ListPaneWidth = 400.dp

/** The narrowest a choice's button can be before the choices go in a dropdown instead (at the default text size). */
internal val SegmentMinWidth = 80.dp

/**
 * A config in a window of its own, the whole screen: a form with a field for each value, saying what goes where, or the
 * config's text. Like the settings, the form is pages: the first holds the basics, and every other part of the config
 * (the sign-in, the endpoints, an object inside one of them) is a row that opens a page of its own, with the whole
 * width of the screen for its fields however deep it is. On a wide screen the first page stays on the left and the open
 * one is shown next to it. A field the app doesn't know is kept and shown under "Other fields". Both views edit the same
 * config, and switching between them keeps what was typed.
 *
 * The form works on the config's JSON rather than on the app's model of it, so saving keeps every field, read or not.
 * Saving from the form writes the JSON out again, indented; saved untouched, a config keeps its own text.
 *
 * @param error why the last save was refused, shown at the top
 * @param onSave the config's text; whether it's taken is up to the caller, which passes back [error] when it isn't
 */
@Composable
fun ConfigEditor(
    title: String,
    initialText: String,
    saveLabel: String,
    error: String?,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    // The app's texts, for those its callbacks show
    val res = LocalResources.current
    val schema = configSchema()
    val original = remember(initialText) { ProviderConfigCodec.parseObject(initialText) }
    var root by remember(initialText) { mutableStateOf(original ?: JsonObject(emptyMap())) }
    var jsonText by rememberSaveable(initialText) { mutableStateOf(initialText) }
    var jsonError by remember { mutableStateOf<String?>(null) }
    val kind = root.textOf("kind")
    val sections = schema.sectionsFor(kind)
    // A config that isn't JSON yet, or of a kind the form doesn't know, opens as text
    var mode by rememberSaveable(initialText) { mutableStateOf(if (original != null && schema.sectionsFor(original.textOf("kind")) != null) EditorMode.FORM else EditorMode.JSON) }
    var confirmDiscard by remember { mutableStateOf(false) }
    // The pages opened from the first one, the one on top last
    val stack = remember(initialText) { mutableStateListOf<Page>() }
    val stash = remember(initialText) { mutableMapOf<List<String>, JsonElement>() }
    val pageStates = rememberSaveableStateHolder()

    // The text to save: the form's config, written out only when it differs from the text, so formatting isn't lost
    fun currentText(): String = when (mode) {
        EditorMode.JSON -> jsonText
        EditorMode.FORM -> if (ProviderConfigCodec.parseObject(jsonText) == root) jsonText else ProviderConfigCodec.format(root)
    }
    val changed = when (mode) {
        EditorMode.JSON -> jsonText != initialText
        EditorMode.FORM -> root != original
    }
    val close = { if (changed) confirmDiscard = true else onDismiss() }

    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        PageDialogBars()
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            // Down to the edge of the screen: the pages scroll on under the navigation bar, with room for it at their end
            BoxWithConstraints(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                val twoPane = maxWidth >= TwoPaneMinWidth
                val formShown = mode == EditorMode.FORM && sections != null
                // Two panes always show a page next to the first one: the first part that has a page of its own
                val firstPaged = sections?.firstOrNull { !it.startOpen }
                LaunchedEffect(twoPane, formShown, firstPaged) {
                    if (twoPane && formShown && stack.isEmpty() && firstPaged != null) stack.add(Page.OfSection(firstPaged))
                }
                val lowest = if (twoPane && firstPaged != null) 1 else 0
                val pop: () -> Unit = { stack.removeAt(stack.lastIndex) }
                val goBack: () -> Unit = { if (formShown && stack.size > lowest) pop() else close() }
                BackHandler(onBack = goBack)

                val form = FormState(
                    root = root,
                    onChange = { root = it },
                    open = { stack.add(it) },
                    back = { if (stack.size > lowest) pop() },
                    stash = stash
                )
                // From the first page, a page replaces whatever was open, which matters with two panes
                val openFromFirst: (Page) -> Unit = { stack.clear(); stack.add(it) }
                val configName = root.textOf("name")?.takeIf { it.isNotBlank() }
                // On one pane the page on top fills the screen, and the bar is its own
                val fullPage = if (formShown && !twoPane) stack.lastOrNull() else null

                Column(modifier = Modifier.fillMaxSize()) {
                    EditorTopBar(
                        back = fullPage != null,
                        title = fullPage?.title ?: title,
                        subtitle = if (fullPage != null) stack.trail().ifEmpty { configName.orEmpty() }
                        else listOfNotNull(configName, schema.kindLabel(kind)).joinToString(" · "),
                        onNavigate = goBack,
                        saveLabel = saveLabel,
                        onSave = { onSave(currentText()) }
                    )

                    // Folds away as a page slides in, rather than the page jumping up by its height
                    val reduceMotion = LocalReduceMotion.current
                    AnimatedVisibility(
                        visible = fullPage == null,
                        enter = if (reduceMotion) EnterTransition.None else expandVertically(tween(PAGE_TRANSITION_MS)) + fadeIn(tween(PAGE_TRANSITION_MS)),
                        exit = if (reduceMotion) ExitTransition.None else shrinkVertically(tween(PAGE_TRANSITION_MS)) + fadeOut(tween(150))
                    ) {
                        ModeSwitch(mode) { entry ->
                            if (entry == EditorMode.JSON) {
                                jsonText = currentText()
                                jsonError = null
                                mode = entry
                            } else {
                                val parsed = ProviderConfigCodec.parseObject(jsonText)
                                when {
                                    parsed == null -> jsonError = res.getString(R.string.settings_the_json_can_t_be)
                                    schema.sectionsFor(parsed.textOf("kind")) == null ->
                                        jsonError = res.getString(R.string.settings_set_kind_to_generic_rest)
                                    else -> {
                                        root = parsed
                                        jsonError = null
                                        // The text may have changed the kind, and with it the pages
                                        stack.clear()
                                        mode = entry
                                    }
                                }
                            }
                        }
                    }

                    (error ?: jsonError)?.let { ErrorBanner(it) }

                    when {
                        !formShown -> JsonPage(jsonText, onChange = { jsonText = it; jsonError = null }, modifier = Modifier.weight(1f))
                        twoPane -> Row(modifier = Modifier.weight(1f)) {
                            Box(modifier = Modifier.width(ListPaneWidth).fillMaxHeight()) {
                                pageStates.SaveableStateProvider(FIRST_PAGE_KEY) {
                                    FirstPage(sections, form, selected = stack.firstOrNull(), onOpen = openFromFirst)
                                }
                            }
                            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                val page = stack.lastOrNull()
                                if (page != null) PaneHeader(page.title, stack.trail(), canGoBack = stack.size > 1, onBack = goBack)
                                PageTransition(stack.size, page, pageStates, Modifier.weight(1f)) { shown ->
                                    shown?.let { PageContent(it, sections, form) }
                                }
                            }
                        }
                        else -> PageTransition(stack.size, stack.lastOrNull(), pageStates, Modifier.weight(1f)) { shown ->
                            if (shown == null) FirstPage(sections, form, selected = null, onOpen = openFromFirst)
                            else PageContent(shown, sections, form)
                        }
                    }
                }
            }
        }

        if (confirmDiscard) {
            AlertDialog(
                onDismissRequest = { confirmDiscard = false },
                title = { Text(stringResource(R.string.settings_discard_your_changes)) },
                text = { Text(stringResource(R.string.settings_what_you_changed_in_this)) },
                confirmButton = { TextButton(onClick = { confirmDiscard = false; onDismiss() }) { Text(stringResource(R.string.settings_discard)) } },
                dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.settings_keep_editing)) } }
            )
        }
    }
}

/** Going deeper slides the new page in from the end, coming back from the start, as in the settings. */
@Composable
private fun PageTransition(
    depth: Int,
    page: Page?,
    states: SaveableStateHolder,
    modifier: Modifier,
    content: @Composable (Page?) -> Unit
) {
    val reduceMotion = LocalReduceMotion.current
    AnimatedContent(
        targetState = depth to page,
        transitionSpec = {
            val forward = when {
                targetState.first > initialState.first -> true
                targetState.first < initialState.first -> false
                // Another section next to the first page, with two panes
                else -> null
            }
            pageTransition(forward, reduceMotion)
        },
        label = "configPage",
        modifier = modifier.fillMaxWidth()
    ) { (_, shown) ->
        states.SaveableStateProvider(shown?.key ?: FIRST_PAGE_KEY) { content(shown) }
    }
}

// ---- The editor's frame ----

@Composable
private fun EditorTopBar(
    back: Boolean,
    title: String,
    subtitle: String,
    onNavigate: () -> Unit,
    saveLabel: String,
    onSave: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)
    ) {
        IconButton(onClick = onNavigate) {
            if (back) Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.files_back))
            else Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.settings_close))
        }
        Column(modifier = Modifier.weight(1f).padding(start = 4.dp, end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Button(onClick = onSave) { Text(saveLabel) }
    }
}

/** The title of the page open next to the first one, with two panes; with the way back when it's deeper than a section. */
@Composable
private fun PaneHeader(title: String, trail: String, canGoBack: Boolean, onBack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (canGoBack) 4.dp else 16.dp, end = 16.dp)
    ) {
        if (canGoBack) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.files_back)) }
            Spacer(Modifier.width(4.dp))
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (trail.isNotEmpty()) {
                Text(trail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ModeSwitch(mode: EditorMode, onSelect: (EditorMode) -> Unit) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            EditorMode.entries.forEachIndexed { index, entry ->
                SegmentedButton(
                    selected = mode == entry,
                    onClick = { if (entry != mode) onSelect(entry) },
                    shape = SegmentedButtonDefaults.itemShape(index, EditorMode.entries.size)
                ) { Text(stringResource(entry.labelRes)) }
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .clip(AppShapes.Medium)
                .background(MaterialTheme.colorScheme.errorContainer)
                .padding(12.dp)
        )
    }
}

// ---- Previews ----

/** The bundled example config of each kind the form knows (docs/provider-configs, which are the app's assets). */
private val ExampleConfigFiles = mapOf("webdav" to "webdav.json", "s3" to "s3.json", "smb" to "smb.json", "generic_rest" to "rest.json")

/** The text of the example [file]; an empty object when the preview can't read it. */
@Composable
private fun exampleConfigText(file: String): String {
    val context = LocalContext.current
    return remember(file) { runCatching { context.assets.open(file).bufferedReader().use { it.readText() } }.getOrDefault("{}") }
}

@Composable
private fun ConfigEditorPreview(kind: String, error: String? = null) {
    PreviewTheme {
        ConfigEditor(
            title = "Edit host",
            initialText = exampleConfigText(ExampleConfigFiles.getValue(kind)),
            saveLabel = "Save",
            error = error,
            onSave = {},
            onDismiss = {}
        )
    }
}

/** The first page of a WebDAV host's config: its basics, and a row for each of its other parts. */
@ScreenPreviews
@Composable
private fun ConfigEditorWebDavPreview() = ConfigEditorPreview("webdav")

@ScreenPreviews
@Composable
private fun ConfigEditorS3Preview() = ConfigEditorPreview("s3")

@ScreenPreviews
@Composable
private fun ConfigEditorSmbPreview() = ConfigEditorPreview("smb")

/** A REST host (the example API), with why the last save was refused at the top. */
@ScreenPreviews
@Composable
private fun ConfigEditorRestPreview() = ConfigEditorPreview("generic_rest", error = "The base URL has to use https.")

/** Text which isn't a config the form can show opens as text. */
@ScreenPreviews
@Composable
private fun ConfigEditorJsonPreview() {
    PreviewTheme {
        ConfigEditor(title = "Add host", initialText = "{\n  \"kind\": \"ftp\",\n  \"name\": \"Not a kind this app knows\"\n}", saveLabel = "Add", error = null, onSave = {}, onDismiss = {})
    }
}

/**
 * How many parts each kind's form has besides the one open at first (Sign-in, Endpoints, ...): the pages of the preview
 * below, by their place, as their titles are in the app's language, which a parameter provider can't read.
 */
private val PreviewSectionCounts = mapOf("webdav" to 3, "s3" to 2, "smb" to 3, "generic_rest" to 4)

/** Every page the form opens, for each example config: each part of it (Sign-in, Endpoints, ...), and an endpoint. */
private class ConfigPageProvider : PreviewParameterProvider<Pair<String, String>> {
    override val values = ExampleConfigFiles.keys.asSequence().flatMap { kind ->
        (0 until PreviewSectionCounts.getValue(kind)).map { kind to "section:$it" }
    } + sequenceOf("generic_rest" to "endpoint:upload", "generic_rest" to "other")
}

/**
 * One page of the form, [page] being a config's kind and the page: "section:" and its place among the parts folded at
 * first, "endpoint:" and an endpoint's name, or "other" for the fields the form doesn't know.
 */
@ScreenPreviews
@Composable
private fun ConfigEditorPagePreview(@PreviewParameter(ConfigPageProvider::class) page: Pair<String, String>) {
    val schema = configSchema()
    PreviewTheme {
        val (kind, title) = page
        val text = exampleConfigText(ExampleConfigFiles.getValue(kind))
        // The example, and a field the form doesn't know, for Other fields
        val root = remember(text) {
            (ProviderConfigCodec.parseObject(text) ?: JsonObject(emptyMap())).with("comment", JsonPrimitive("A field the form doesn't know"))
        }
        val sections = schema.sectionsFor(kind).orEmpty()
        val form = FormState(root = root, onChange = {}, open = {}, back = {}, stash = remember { mutableMapOf() })
        val shown: Page = when {
            title.startsWith("endpoint:") -> Page.OfEndpoint(title.removePrefix("endpoint:"))
            title == "other" -> Page.OtherFields
            else -> Page.OfSection(sections.filterNot { it.startOpen }[title.removePrefix("section:").toInt()])
        }
        Column {
            PaneHeader(shown.title, trail = root.textOf("name").orEmpty(), canGoBack = true, onBack = {})
            Box(Modifier.weight(1f)) { PageContent(shown, sections, form) }
        }
    }
}
