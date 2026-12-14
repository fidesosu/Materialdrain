package tools.senko.materialdrain.text

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.only
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import tools.senko.materialdrain.ui.icons.filled.Code

/** The text with its tokens coloured. Plain text in between is left as it is. */
fun highlightedCode(code: String, language: SourceLanguage?, colors: CodeColors): AnnotatedString {
    // A failure to match must never take the app down: the text is then shown plain
    val tokens = try {
        tokenize(code, language)
    } catch (e: StackOverflowError) {
        emptyList()
    } catch (e: RuntimeException) {
        emptyList()
    }
    return buildAnnotatedString {
        append(code)
        tokens.forEach { token ->
            colors.styleOf(token.kind)?.let { addStyle(it, token.start, token.end.coerceAtMost(code.length)) }
        }
    }
}

/**
 * The colour of each kind of token. Two sets, made for code on a light and on a dark background (after GitHub's), as
 * the theme's own colours are too few and too close to each other to tell a type from a call from a key.
 */
data class CodeColors(
    val keyword: Color,
    val string: Color,
    val escape: Color,
    val comment: Color,
    val number: Color,
    val type: Color,
    val function: Color,
    val property: Color,
    val annotation: Color,
    val variable: Color,
    val tag: Color,
    val attribute: Color,
    val heading: Color,
    val inserted: Color,
    val deleted: Color,
) {
    fun styleOf(kind: TokenKind): SpanStyle? = when (kind) {
        TokenKind.PLAIN -> null
        TokenKind.KEYWORD -> SpanStyle(color = keyword, fontWeight = FontWeight.SemiBold)
        TokenKind.STRING -> SpanStyle(color = string)
        TokenKind.ESCAPE -> SpanStyle(color = escape, fontWeight = FontWeight.SemiBold)
        TokenKind.COMMENT -> SpanStyle(color = comment, fontStyle = FontStyle.Italic)
        TokenKind.NUMBER, TokenKind.LITERAL -> SpanStyle(color = number)
        TokenKind.TYPE -> SpanStyle(color = type)
        TokenKind.FUNCTION -> SpanStyle(color = function)
        TokenKind.PROPERTY -> SpanStyle(color = property)
        TokenKind.ANNOTATION -> SpanStyle(color = annotation)
        TokenKind.VARIABLE -> SpanStyle(color = variable)
        TokenKind.TAG -> SpanStyle(color = tag)
        TokenKind.ATTRIBUTE -> SpanStyle(color = attribute)
        TokenKind.HEADING -> SpanStyle(color = heading, fontWeight = FontWeight.Bold)
        TokenKind.STRONG -> SpanStyle(fontWeight = FontWeight.Bold)
        TokenKind.EMPHASIS -> SpanStyle(fontStyle = FontStyle.Italic)
        TokenKind.INSERTED -> SpanStyle(color = inserted, background = inserted.copy(alpha = 0.12f))
        TokenKind.DELETED -> SpanStyle(color = deleted, background = deleted.copy(alpha = 0.12f))
    }
}

private val LightCodeColors = CodeColors(
    keyword = Color(0xFFCF222E), string = Color(0xFF0A3069), escape = Color(0xFF0550AE), comment = Color(0xFF6E7781),
    number = Color(0xFF0550AE), type = Color(0xFF953800), function = Color(0xFF8250DF), property = Color(0xFF116329),
    annotation = Color(0xFF8250DF), variable = Color(0xFF953800), tag = Color(0xFF116329), attribute = Color(0xFF0550AE),
    heading = Color(0xFF0550AE), inserted = Color(0xFF116329), deleted = Color(0xFF82071E)
)

private val DarkCodeColors = CodeColors(
    keyword = Color(0xFFFF7B72), string = Color(0xFFA5D6FF), escape = Color(0xFF79C0FF), comment = Color(0xFF8B949E),
    number = Color(0xFF79C0FF), type = Color(0xFFFFA657), function = Color(0xFFD2A8FF), property = Color(0xFF7EE787),
    annotation = Color(0xFFD2A8FF), variable = Color(0xFFFFA657), tag = Color(0xFF7EE787), attribute = Color(0xFF79C0FF),
    heading = Color(0xFF79C0FF), inserted = Color(0xFF7EE787), deleted = Color(0xFFFFA198)
)

/** The set that reads on the code's background, which follows light and dark mode. */
@Composable
internal fun codeColors(): CodeColors =
    if (MaterialTheme.colorScheme.surfaceContainerHighest.luminance() < 0.5f) DarkCodeColors else LightCodeColors

/**
 * Code typed in a text field, coloured as the previews colour it; only the colours change, not the text, so the cursor
 * stays where it is. The last text and its colours are kept, as a field asks again on every change of its own.
 */
private class CodeHighlighting(private val language: SourceLanguage?, private val colors: CodeColors) : VisualTransformation {
    private var last: AnnotatedString? = null
    private var lastHighlighted: AnnotatedString? = null

    override fun filter(text: AnnotatedString): TransformedText {
        val highlighted = lastHighlighted?.takeIf { text == last } ?: highlightedCode(text.text, language, colors)
        last = text
        lastHighlighted = highlighted
        return TransformedText(highlighted, OffsetMapping.Identity)
    }
}

/** A text field's [VisualTransformation] that colours its text as code of [language], see [CodeHighlighting]. */
@Composable
fun rememberCodeHighlighting(language: SourceLanguage?): VisualTransformation {
    val colors = codeColors()
    return remember(language, colors) { CodeHighlighting(language, colors) }
}
