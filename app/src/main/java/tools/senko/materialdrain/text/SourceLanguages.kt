package tools.senko.materialdrain.text

import tools.senko.materialdrain.files.key

/**
 * Syntax highlighting for text previews. Two parts:
 * - the language list, [SourceLanguages.byExtension]: which file extension is which language. This is the part to
 *   extend by hand when a file type is missing.
 * - automatic: the tokenizer, which finds comments, strings, numbers, keywords, types, calls, keys and the like for the
 *   language it's given, and the detection of a language from a `#!` line when the extension is not in the list.
 *
 * Everything here is plain Kotlin, so it can be tested on the JVM. The colours are applied by the UI.
 */

/** How a language is written, which decides what the tokenizer looks for. */
enum class SyntaxFamily {
    /** Line comments with two slashes and block comments in slash-star form; double, single and backtick strings: C-like languages, JavaScript, Kotlin, Go... */
    C_LIKE,
    /** # comments: Python, shell, Ruby, PowerShell */
    HASH,
    /** -- comments: SQL, Lua */
    DASH,
    /** JSON: keys, strings, numbers and true/false/null */
    DATA,
    /** YAML, TOML, INI and properties: keys before `:` or `=`, `[section]` headers, # comments */
    CONFIG,
    /** Style sheets: selectors, properties, values */
    CSS,
    /** HTML, XML, SVG: tags, attributes, entities, comments */
    MARKUP,
    /** Headings, emphasis, code, links, lists and quotes */
    MARKDOWN,
    /** Added and removed lines of a diff or patch */
    DIFF,
    /** Log files: the levels (ERROR, WARN...), times and numbers */
    LOG,
    /** No highlighting at all */
    PLAIN,
}

/**
 * A language the previews can highlight.
 *
 * @param literals words which are values rather than keywords (true, null...); coloured like numbers
 * @param types capitalized words are types, and ALL_CAPS ones constants
 * @param templates `$name` and `${...}` inside double-quoted (and backtick) strings are filled in, as in Kotlin or shell
 * @param variables `$name` outside strings is a variable, as in shell or PHP
 * @param tripleQuotes `"""` strings, which can run over several lines
 * @param annotations `@Name` is an annotation (or a decorator, in Python)
 */
data class SourceLanguage(
    val name: String,
    val family: SyntaxFamily,
    val keywords: Set<String> = emptySet(),
    /** SQL keywords are written in any case */
    val caseInsensitive: Boolean = false,
    val literals: Set<String> = setOf("true", "false", "null"),
    val types: Boolean = false,
    val templates: Boolean = false,
    val variables: Boolean = false,
    val tripleQuotes: Boolean = false,
    val annotations: Boolean = false,
)

private fun words(text: String) = text.split(' ', '\n').filter { it.isNotBlank() }.toSet()

object SourceLanguages {
    private val kotlin = SourceLanguage(
        "Kotlin", SyntaxFamily.C_LIKE,
        words(
            "fun val var class object interface return if else when for while do try catch finally throw import package is in as " +
                "override private public protected internal data sealed companion init this super suspend typealias enum annotation " +
                "open abstract final lateinit const inline reified vararg operator infix tailrec external break continue where by " +
                "get set constructor out value"
        ),
        types = true, templates = true, tripleQuotes = true, annotations = true
    )
    private val java = SourceLanguage(
        "Java", SyntaxFamily.C_LIKE,
        words(
            "class public private protected static void int long short byte boolean double float char return if else for while do " +
                "switch case default break continue new import package try catch finally throw throws final abstract extends " +
                "implements interface enum this super synchronized volatile transient instanceof record var yield sealed permits"
        ),
        types = true, annotations = true
    )
    private val javascript = SourceLanguage(
        "JavaScript", SyntaxFamily.C_LIKE,
        words(
            "function const let var return if else for while do switch case default break continue class extends import export " +
                "from default new this super async await try catch finally throw typeof instanceof in of delete void yield static get set"
        ),
        literals = setOf("true", "false", "null", "undefined", "NaN", "Infinity"),
        types = true, templates = true, annotations = true
    )
    private val typescript = javascript.copy(name = "TypeScript", keywords = javascript.keywords + words("type interface enum implements readonly as is keyof declare namespace abstract private public protected"))
    private val python = SourceLanguage(
        "Python", SyntaxFamily.HASH,
        words("def class return if elif else for while import from as with try except finally raise lambda pass yield in is not and or async await global nonlocal del assert break continue match case"),
        literals = setOf("True", "False", "None", "self", "cls"),
        types = true, tripleQuotes = true, annotations = true
    )
    private val shell = SourceLanguage(
        "Shell", SyntaxFamily.HASH,
        words("if then else elif fi for do done while until case esac function return export local in select break continue readonly declare unset shift source exit"),
        literals = setOf("true", "false"),
        templates = true, variables = true
    )
    private val powershell = SourceLanguage(
        "PowerShell", SyntaxFamily.HASH,
        words("function param if elseif else foreach for while do switch return try catch finally throw begin process end in"),
        literals = setOf("\$true", "\$false", "\$null"),
        templates = true, variables = true
    )
    private val c = SourceLanguage(
        "C", SyntaxFamily.C_LIKE,
        words("int char void short long float double signed unsigned return if else for while do struct union enum typedef sizeof static const extern volatile register inline break continue switch case default goto"),
        literals = setOf("NULL", "true", "false"),
        types = true
    )
    private val cpp = c.copy(name = "C++", keywords = c.keywords + words("class namespace public private protected template typename using new delete virtual override final this auto bool constexpr noexcept nullptr operator friend explicit mutable"))
    private val csharp = SourceLanguage(
        "C#", SyntaxFamily.C_LIKE,
        words("class struct record interface enum public private protected internal static readonly const void int long string bool double float decimal object var return if else for foreach while do switch case default break continue new using namespace async await try catch finally throw this base override virtual abstract sealed get set in out ref is as"),
        types = true, templates = true
    )
    private val go = SourceLanguage(
        "Go", SyntaxFamily.C_LIKE,
        words("func var const return if else for range package import struct interface type map chan go defer select switch case default break continue fallthrough goto"),
        literals = setOf("nil", "true", "false", "iota"),
        types = true
    )
    private val rust = SourceLanguage(
        "Rust", SyntaxFamily.C_LIKE,
        words("fn let mut pub struct enum impl use mod match return if else for while loop trait where as in ref move async await const static unsafe extern crate dyn type break continue self Self super"),
        literals = setOf("true", "false", "None", "Some", "Ok", "Err"),
        types = true
    )
    private val swift = SourceLanguage(
        "Swift", SyntaxFamily.C_LIKE,
        words("func let var class struct enum protocol extension return if else for while repeat guard in import switch case default break continue where self Self init deinit throws throw try catch async await private public internal fileprivate static override"),
        literals = setOf("nil", "true", "false"),
        types = true, tripleQuotes = true, annotations = true
    )
    private val dart = SourceLanguage(
        "Dart", SyntaxFamily.C_LIKE,
        words("class extends implements with mixin abstract final const var void return if else for while do switch case default break continue new import export library part async await try catch finally throw this super static get set late required"),
        types = true, templates = true, tripleQuotes = true, annotations = true
    )
    private val scala = SourceLanguage(
        "Scala", SyntaxFamily.C_LIKE,
        words("def val var class object trait extends with case match return if else for while do yield import package new this super override private protected sealed abstract implicit lazy type"),
        types = true, templates = true, tripleQuotes = true, annotations = true
    )
    private val php = SourceLanguage(
        "PHP", SyntaxFamily.C_LIKE,
        words("function class public private protected static return if else elseif for foreach while do switch case default break continue echo new use namespace try catch finally throw extends implements interface trait abstract final as fn match"),
        types = true, templates = true, variables = true
    )
    private val ruby = SourceLanguage(
        "Ruby", SyntaxFamily.HASH,
        words("def end class module if elsif else unless do while until for in case when return require require_relative include extend yield begin rescue ensure raise then attr_accessor attr_reader"),
        literals = setOf("nil", "true", "false", "self"),
        types = true, templates = true
    )
    private val sql = SourceLanguage(
        "SQL", SyntaxFamily.DASH,
        words("select from where insert update delete join left right inner outer full cross on and or not create table into values set order by group having limit offset as distinct drop alter index primary key foreign references union all exists in between like is case when then else end with returning view trigger begin commit rollback"),
        caseInsensitive = true,
        literals = setOf("null", "true", "false")
    )
    private val lua = SourceLanguage(
        "Lua", SyntaxFamily.DASH,
        words("local function end if then else elseif for while do return and or not in repeat until break goto"),
        literals = setOf("nil", "true", "false")
    )
    private val css = SourceLanguage("CSS", SyntaxFamily.CSS)
    private val json = SourceLanguage("JSON", SyntaxFamily.DATA)
    private val yaml = SourceLanguage("YAML", SyntaxFamily.CONFIG, literals = setOf("true", "false", "null", "yes", "no", "on", "off", "~"))
    private val toml = SourceLanguage("TOML", SyntaxFamily.CONFIG, literals = setOf("true", "false"))
    private val ini = SourceLanguage("INI", SyntaxFamily.CONFIG, literals = setOf("true", "false", "yes", "no", "on", "off"))
    private val markup = SourceLanguage("Markup", SyntaxFamily.MARKUP)
    private val gradle = SourceLanguage(
        "Gradle", SyntaxFamily.C_LIKE,
        words("def task plugins dependencies repositories implementation api testImplementation android apply id version val var fun"),
        types = true, templates = true, tripleQuotes = true
    )
    private val diff = SourceLanguage("Diff", SyntaxFamily.DIFF)
    private val log = SourceLanguage("Log", SyntaxFamily.LOG)
    private val plain = SourceLanguage("Text", SyntaxFamily.PLAIN)
    private val markdown = SourceLanguage("Markdown", SyntaxFamily.MARKDOWN)

    /**
     * THE LIST: file extension (without the dot, lowercase) to language. Add a line here to make a type previewable
     * and highlighted. An extension which is not in this list is still previewed when its type is text.
     */
    val byExtension: Map<String, SourceLanguage> = mapOf(
        "kt" to kotlin, "kts" to kotlin,
        "java" to java,
        "js" to javascript, "mjs" to javascript, "cjs" to javascript, "jsx" to javascript,
        "ts" to typescript, "tsx" to typescript, "mts" to typescript,
        "py" to python, "pyw" to python,
        "sh" to shell, "bash" to shell, "zsh" to shell,
        "ps1" to powershell, "psm1" to powershell,
        "c" to c, "h" to c,
        "cpp" to cpp, "cc" to cpp, "cxx" to cpp, "hpp" to cpp, "hh" to cpp,
        "cs" to csharp,
        "go" to go,
        "rs" to rust,
        "swift" to swift,
        "dart" to dart,
        "scala" to scala, "sc" to scala,
        "php" to php,
        "rb" to ruby,
        "sql" to sql,
        "lua" to lua,
        "css" to css, "scss" to css, "less" to css,
        "json" to json, "jsonc" to json, "json5" to json, "webmanifest" to json,
        "yml" to yaml, "yaml" to yaml,
        "toml" to toml,
        "ini" to ini, "cfg" to ini, "conf" to ini, "properties" to ini,
        "gradle" to gradle,
        "html" to markup, "htm" to markup, "xhtml" to markup, "xml" to markup, "config" to markup, "svg" to markup, "vue" to markup, "svelte" to markup,
        "md" to markdown, "markdown" to markdown,
        "diff" to diff, "patch" to diff,
        "log" to log,
        "txt" to plain, "csv" to plain, "tsv" to plain, "rtf" to plain,
    )

    /** Shebang names (`#!/usr/bin/env python3`) that tell the language when there is no extension to go by. */
    val byShebang: Map<String, SourceLanguage> = mapOf(
        "python" to python, "sh" to shell, "bash" to shell, "zsh" to shell, "node" to javascript, "ruby" to ruby, "php" to php, "lua" to lua,
        "pwsh" to powershell,
    )
}

/** The language of a file: from its extension when that's in the list, otherwise from a `#!` first line. */
fun languageFor(fileName: String, firstLine: String? = null): SourceLanguage? {
    val extension = fileName.substringAfterLast('.', "").lowercase()
    if (extension.isNotEmpty() && fileName.contains('.')) {
        SourceLanguages.byExtension[extension]?.let { return it }
    }
    val shebang = firstLine?.takeIf { it.startsWith("#!") } ?: return null
    val interpreter = shebang.substringAfterLast('/').substringAfterLast(' ').trim()
    return SourceLanguages.byShebang.entries.firstOrNull { interpreter.startsWith(it.key) }?.value
}

/** Types which are text, though not text/... */
private val TEXT_MIME_TYPES = setOf(
    "application/json", "application/xml", "application/javascript", "application/rss+xml", "application/atom+xml",
    "application/rtf", "application/x-sh", "application/x-csh", "application/x-python", "application/x-perl",
)

/**
 * Whether the file is shown as text: it has a known source or text extension, or a text type. Used by both the file
 * details and the Upload screen, so the two agree. Audio and video never are, whatever the extension says: `.ts` is
 * TypeScript but also an MPEG video.
 */
fun isTextFile(fileName: String, mimeType: String?): Boolean {
    val type = mimeType?.substringBefore(';')?.trim()?.lowercase()
    if (type != null && (type.startsWith("audio/") || type.startsWith("video/"))) return false
    val extension = fileName.substringAfterLast('.', "").lowercase()
    if (extension.isNotEmpty() && SourceLanguages.byExtension.containsKey(extension)) return true
    return type != null && (type.startsWith("text/") || type in TEXT_MIME_TYPES)
}
