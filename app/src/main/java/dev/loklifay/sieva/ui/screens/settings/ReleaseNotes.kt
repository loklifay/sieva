package dev.loklifay.sieva.ui.screens.settings

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

enum class NoteStyle { HEADING, BULLET, TEXT }

data class NoteLine(val style: NoteStyle, val text: AnnotatedString)

private val HEADING = Regex("""#{1,6}\s+(.*)""")
private val BULLET = Regex("""[-*]\s+(.*)""")
private val LINK = Regex("""\[([^\]]+)]\([^)]*\)""")
private val BOLD = Regex("""\*\*(.+?)\*\*""")

/** Supports headings, bullets and bold. Code and links become plain text, an indented line continues its bullet. */
internal fun releaseNotes(markdown: String): List<NoteLine> {
    val blocks = mutableListOf<Pair<NoteStyle, String>>()
    markdown.lines().filter(String::isNotBlank).forEach { raw ->
        val line = raw.trim()
        val heading = HEADING.matchEntire(line)
        val bullet = BULLET.matchEntire(line)
        val last = blocks.lastOrNull()
        when {
            heading != null -> blocks += NoteStyle.HEADING to heading.groupValues[1]
            bullet != null -> blocks += NoteStyle.BULLET to bullet.groupValues[1]
            raw.first().isWhitespace() && last?.first == NoteStyle.BULLET ->
                blocks[blocks.lastIndex] = NoteStyle.BULLET to "${last.second} $line"
            else -> blocks += NoteStyle.TEXT to line
        }
    }
    return blocks.map { (style, text) -> NoteLine(style, inline(text)) }
}

private fun inline(markdown: String): AnnotatedString = buildAnnotatedString {
    val plain = markdown.replace(LINK, "$1").replace("`", "")
    var end = 0
    BOLD.findAll(plain).forEach { match ->
        append(plain.substring(end, match.range.first))
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(match.groupValues[1]) }
        end = match.range.last + 1
    }
    append(plain.substring(end))
}
