package tools.senko.materialdrain.settings.ui.configeditor

import tools.senko.materialdrain.ui.theme.AppShapes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import tools.senko.materialdrain.ui.icons.automirrored.filled.KeyboardArrowRight
import tools.senko.materialdrain.ui.icons.filled.Delete
import tools.senko.materialdrain.ui.icons.filled.ExpandLess
import tools.senko.materialdrain.ui.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import tools.senko.materialdrain.text.languageFor
import tools.senko.materialdrain.provider.api.HostScreen
import tools.senko.materialdrain.ui.LocalReduceMotion
import tools.senko.materialdrain.ui.components.DotScrollbar
import tools.senko.materialdrain.text.rememberCodeHighlighting
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

/** The widest a page's fields grow: wider, lines get too long to read and fields look stretched. */
internal val ContentMaxWidth = 640.dp

internal const val FIRST_PAGE_KEY = "first"

// ---- Pages ----

/** A page of the form past the first: a section, an object inside the config, one endpoint, or the fields the app doesn't read. */
internal sealed interface Page {
    @get:Composable
    val title: String
    /** Tells pages apart, for what each one remembers: how far it's scrolled, what's unfolded. */
    val key: String

    data class OfSection(val section: Section) : Page {
        override val title: String @Composable get() = section.title
        override val key get() = "section:${section.title}"
    }

    /** An object of its own, e.g. the sign-in request, at [path]. */
    data class OfGroup(val spec: FieldSpec, val fields: List<FieldSpec>, val path: List<String>) : Page {
        override val title: String @Composable get() = spec.label
        override val key get() = "group:${path.joinToString("/")}"
    }

    data class OfEndpoint(val name: String) : Page {
        override val title: String @Composable get() = name
        override val key get() = "endpoint:$name"
        val path get() = listOf("endpoints", name)
    }

    data object OtherFields : Page {
        override val title: String @Composable get() = stringResource(R.string.settings_other_fields)
        override val key = "other"
    }
}

/** The pages under the one on top, as "Sign-in › Username and password". */
@Composable
internal fun List<Page>.trail(): String = dropLast(1).map { it.title }.joinToString(" › ")

/**
 * What every part of the form reaches: the config being edited, and the pages.
 *
 * @param stash the objects turned off, by their path, so turning one back on brings back what it held
 */
internal class FormState(
    val root: JsonObject,
    private val onChange: (JsonObject) -> Unit,
    val open: (Page) -> Unit,
    val back: () -> Unit,
    private val stash: MutableMap<List<String>, JsonElement>
) {
    fun setObject(path: List<String>, obj: JsonObject) = onChange(if (path.isEmpty()) obj else root.withAt(path, obj))

    fun setAt(path: List<String>, value: JsonElement?) = onChange(root.withAt(path, value))

    /** Turns the object at [path] on (with what it held before, or what it needs) or off. */
    fun turn(path: List<String>, fields: List<FieldSpec>, on: Boolean) {
        if (on) {
            setAt(path, stash.remove(path) ?: startingObject(fields))
        } else {
            root.valueAt(path)?.let { stash[path] = it }
            setAt(path, null)
        }
    }
}

/** A new object of [fields]: the ones it can't do without, at their defaults. */
private fun startingObject(fields: List<FieldSpec>): JsonObject =
    JsonObject(fields.filter { it.required }.mapNotNull { spec -> spec.default?.let { spec.key to it } }.toMap(LinkedHashMap()))

/** What a section's page edits: the fields of its one object when that's all it holds (the sign-in, the details), at that object. */
internal fun Section.content(): Pair<List<String>, List<FieldSpec>> {
    val only = fields.singleOrNull()
    val group = only?.kind as? FieldKind.Group
    return if (only != null && group != null) listOf(only.key) to group.fields else emptyList<String>() to fields
}

@Composable
internal fun PageContent(page: Page, sections: List<Section>, form: FormState) {
    when (page) {
        is Page.OfSection -> SectionPage(page.section, form)
        is Page.OfGroup -> GroupPage(page, form)
        is Page.OfEndpoint -> EndpointPage(page, form)
        Page.OtherFields -> OtherFieldsPage(sections, form)
    }
}

/** A page's scrolling column: its fields one under the other, no wider than reads well, centred on a wide screen. */
@Composable
private fun PageColumn(maxWidth: Dp = ContentMaxWidth, content: @Composable ColumnScope.() -> Unit) {
    val scrollState = rememberScrollState()
    Box(modifier = Modifier.fillMaxSize().imePadding()) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.widthIn(max = maxWidth).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content
            )
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
        DotScrollbar(state = scrollState)
    }
}

/**
 * The first page: the sections that matter first (the name, the address) as fields, then a row for each other part of
 * the config, with what it holds, that opens its page.
 *
 * @param selected the page open next to this one, with two panes, so its row shows it
 */
@Composable
internal fun FirstPage(sections: List<Section>, form: FormState, selected: Page?, onOpen: (Page) -> Unit) {
    val schema = configSchema()
    val others = form.root.keys - describedKeys(sections)
    PageColumn {
        sections.filter { it.startOpen }.forEach { section ->
            SectionTitle(section.title)
            FieldsEditor(section.fields, emptyList(), form)
        }
        val paged = sections.filterNot { it.startOpen }
        if (paged.isNotEmpty() || others.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 8.dp)) {
                paged.forEach { section ->
                    val page = Page.OfSection(section)
                    val (path, fields) = section.content()
                    val obj = form.root.at(path)
                    NavRow(
                        title = section.title,
                        summary = summaryOf(fields, obj).ifEmpty { stringResource(R.string.settings_nothing_set_yet) },
                        problem = hasProblem(fields, obj, schema),
                        selected = selected == page,
                        onClick = { onOpen(page) }
                    )
                }
                if (others.isNotEmpty()) {
                    NavRow(
                        title = Page.OtherFields.title,
                        summary = others.joinToString(", "),
                        selected = selected == Page.OtherFields,
                        onClick = { onOpen(Page.OtherFields) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionPage(section: Section, form: FormState) {
    val (path, fields) = section.content()
    PageColumn {
        Intro(section.summary)
        FieldsEditor(fields, path, form)
    }
}

/** An object inside the config. One that can be left out altogether has a switch at the top, its fields under it while it's on. */
@Composable
private fun GroupPage(page: Page.OfGroup, form: FormState) {
    val spec = page.spec
    val on = form.root.valueAt(page.path) is JsonObject
    PageColumn {
        Intro(spec.help)
        if (spec.canTurnOff) MainSwitch(spec.label, on) { form.turn(page.path, page.fields, it) }
        if (on || !spec.canTurnOff) FieldsEditor(page.fields, page.path, form)
    }
}

@Composable
private fun EndpointPage(page: Page.OfEndpoint, form: FormState) {
    val schema = configSchema()
    val info = schema.KnownEndpoints.firstOrNull { it.name == page.name }
    var confirmRemove by remember { mutableStateOf(false) }
    PageColumn {
        Intro(info?.let { "${it.area}. ${it.help}" } ?: stringResource(R.string.settings_unknown_name_kept_but_unused))
        FieldsEditor(info?.fields ?: schema.endpointFields(), page.path, form)
        OutlinedButton(
            onClick = { confirmRemove = true },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.padding(top = 8.dp)
        ) {
            Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.settings_remove_endpoint))
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.settings_remove_2, page.name)) },
            text = { Text(info?.let { stringResource(R.string.settings_the_app_stops_using_it, it.help.removeSuffix(".").lowercase()) } ?: stringResource(R.string.settings_it_isn_t_used_by)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    form.setAt(page.path, null)
                    form.back()
                }) { Text(stringResource(R.string.settings_remove)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.settings_keep)) } }
        )
    }
}

/** Fields the app doesn't read, kept as they are and editable as JSON. */
@Composable
private fun OtherFieldsPage(sections: List<Section>, form: FormState) {
    val keys = form.root.keys - describedKeys(sections)
    PageColumn {
        Intro(stringResource(R.string.settings_fields_this_version_doesn_t))
        keys.forEach { key ->
            RawJsonField(key, form.root.getValue(key), onValue = { form.setObject(emptyList(), form.root.with(key, it)) })
        }
    }
}

@Composable
internal fun JsonPage(text: String, onChange: (String) -> Unit, modifier: Modifier) {
    Box(modifier = modifier) {
        PageColumn(maxWidth = 960.dp) {
            OutlinedTextField(
                value = text,
                onValueChange = onChange,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                visualTransformation = rememberCodeHighlighting(remember { languageFor("config.json") }),
                modifier = Modifier.fillMaxWidth().heightIn(min = 320.dp)
            )
        }
    }
}

// ---- Building blocks ----

internal val RowShape = AppShapes.Large

@Composable
internal fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

/** What a page is for, at its top. */
@Composable
private fun Intro(text: String) {
    if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * A row that opens a page: its [title], and a [summary] of what the page holds, in the error colour when something in
 * it is missing ([problem]), as that's no longer in sight.
 */
@Composable
internal fun NavRow(
    title: String,
    summary: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    problem: Boolean = false,
    monospace: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RowShape)
            .background(if (selected) colors.secondaryContainer else colors.surfaceContainerLow)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontFamily = if (monospace) FontFamily.Monospace else null,
                color = if (selected) colors.onSecondaryContainer else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (summary.isNotEmpty()) {
                Text(
                    if (problem) stringResource(R.string.settings_incomplete, summary) else summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (problem) colors.error else colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}

/** The switch at the top of a page for something that's either used or not, as in the system settings. */
@Composable
private fun MainSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(AppShapes.ExtraLarge)
            .background(if (checked) colors.primaryContainer else colors.surfaceContainerHigh)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            color = if (checked) colors.onPrimaryContainer else colors.onSurface,
            modifier = Modifier.weight(1f).padding(end = 12.dp)
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A short line for each set field of [obj], the first few, to show what a page holds without opening it. */
@Composable
internal fun summaryOf(fields: List<FieldSpec>, obj: JsonObject): String =
    fields.filter { it.shownWhen(obj) }.mapNotNull { spec ->
        val value = obj[spec.key]?.takeUnless { it is JsonNull }
            ?: return@mapNotNull if (spec.kind == FieldKind.Screens) stringResource(R.string.settings_every_tab_the_host_can_back) else null
        when (val kind = spec.kind) {
            is FieldKind.Text -> (value as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && !kind.multiline }
            FieldKind.Number -> "${spec.label} ${value.displayText()}"
            FieldKind.Toggle -> spec.label.takeIf { (value as? JsonPrimitive)?.content == "true" }
            is FieldKind.Choice -> kind.options.firstOrNull { it.value.equals((value as? JsonPrimitive)?.content, ignoreCase = true) }?.label
            is FieldKind.Group -> spec.label
            is FieldKind.KeyValues -> "${spec.label} (${(value as? JsonObject)?.size ?: 0})"
            FieldKind.StatusCodes -> value.displayText()
            FieldKind.Screens -> (value as? JsonArray)?.mapNotNull { ScreenEntry.of(it)?.title() }?.joinToString(", ")
            FieldKind.Endpoints -> (value as? JsonObject)?.size?.let { if (it == 1) "1 endpoint" else "$it endpoints" }
        }
    }.distinct().take(4).joinToString(" · ")

/** Whether something [obj] can't do without is missing, in it or in an object inside it. */
internal fun hasProblem(fields: List<FieldSpec>, obj: JsonObject, schema: ConfigSchema): Boolean = fields.filter { it.shownWhen(obj) }.any { spec ->
    val value = obj[spec.key]?.takeUnless { it is JsonNull }
    when (val kind = spec.kind) {
        is FieldKind.Group -> (value != null || spec.required) && hasProblem(kind.fields, value as? JsonObject ?: JsonObject(emptyMap()), schema)
        FieldKind.Endpoints -> {
            val endpoints = value as? JsonObject
            endpoints.isNullOrEmpty() || endpoints.any { (name, endpoint) -> endpointHasProblem(name, endpoint, schema) }
        }
        FieldKind.Screens -> screenEntryProblems(value).isNotEmpty()
        // A field with a default can be left out, the default stands in
        else -> spec.required && spec.default == null && (value == null || (value as? JsonPrimitive)?.let { it.isString && it.content.isBlank() } == true)
    }
}

internal fun endpointHasProblem(name: String, endpoint: JsonElement, schema: ConfigSchema): Boolean =
    hasProblem(schema.KnownEndpoints.firstOrNull { it.name == name }?.fields ?: schema.endpointFields(), endpoint as? JsonObject ?: JsonObject(emptyMap()), schema)

@Composable
private fun RawJsonField(key: String, value: JsonElement, onValue: (JsonElement?) -> Unit) {
    var text by remember(key) { mutableStateOf(value.toString()) }
    var invalid by remember(key) { mutableStateOf(false) }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            val parsed = runCatching { lenientJson.parseToJsonElement(it) }.getOrNull()
            invalid = parsed == null
            parsed?.let(onValue)
        },
        label = { Text(key) },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        isError = invalid,
        supportingText = if (invalid) ({ Text(stringResource(R.string.settings_invalid_json_the_last_valid)) }) else null,
        trailingIcon = { IconButton(onClick = { onValue(null) }) { Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.settings_remove_3, key)) } },
        modifier = Modifier.fillMaxWidth()
    )
}

// ---- Fields ----

/**
 * The fields of the object at [path]: the common ones, then the rest folded under "More options", unfolded from the
 * start when one of them is set. Every field is always there to fill in; one that's emptied is left out of the config,
 * so the app uses its default. A field that only means something given others (see [FieldSpec.shownWhen]) only shows
 * then.
 */
@Composable
private fun FieldsEditor(fields: List<FieldSpec>, path: List<String>, form: FormState) {
    val obj = form.root.at(path)
    val visible = fields.filter { it.shownWhen(obj) }
    val (main, more) = visible.partition { it.common }
    main.forEach { spec -> FieldEditor(spec, path, obj, form) }
    if (more.isNotEmpty()) MoreOptions(more, path, obj, form)
}

@Composable
private fun MoreOptions(fields: List<FieldSpec>, path: List<String>, obj: JsonObject, form: FormState) {
    val setCount = fields.count { obj[it.key] != null && obj[it.key] !is JsonNull }
    var open by rememberSaveable(path.joinToString("/")) { mutableStateOf(setCount > 0) }
    val reduceMotion = LocalReduceMotion.current
    Column(modifier = if (reduceMotion) Modifier else Modifier.animateContentSize()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(AppShapes.Medium)
                .clickable { open = !open }
                .padding(vertical = 12.dp)
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(stringResource(R.string.common_more_options), style = MaterialTheme.typography.titleSmall)
                if (!open) {
                    Text(
                        listOfNotNull("$setCount set".takeIf { setCount > 0 }, fields.joinToString(", ") { it.label }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = if (open) stringResource(R.string.settings_fold) else stringResource(R.string.settings_unfold))
        }
        if (open) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 4.dp)) {
                fields.forEach { spec -> FieldEditor(spec, path, obj, form) }
            }
        }
    }
}

/** What a field starts as when it's added: its default, or an empty value of its kind. */
internal fun initialValue(spec: FieldSpec): JsonElement = spec.default ?: when (val kind = spec.kind) {
    is FieldKind.Text -> JsonPrimitive("")
    FieldKind.Number -> JsonPrimitive(0)
    FieldKind.Toggle -> JsonPrimitive(false)
    is FieldKind.Choice -> JsonPrimitive(kind.options.first().value)
    is FieldKind.Group, is FieldKind.KeyValues, FieldKind.Endpoints -> JsonObject(emptyMap())
    FieldKind.StatusCodes -> JsonArray(listOf(JsonPrimitive(200)))
    FieldKind.Screens -> JsonArray(HostScreen.entries.map { JsonPrimitive(it.name) })
}

/** The help under a field, with its default when it has one. */
@Composable
internal fun helpText(spec: FieldSpec, defaultText: String? = spec.default?.displayText()): String =
    listOfNotNull(spec.help.takeIf { it.isNotEmpty() }, defaultText?.let { stringResource(R.string.app_default, it) }).joinToString(" ")
