package dev.loklifay.sieva.ui.screens.settings

import androidx.compose.ui.text.font.FontWeight
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReleaseNotesTest {
    @Test
    fun `marks and blank lines go and an indented line continues its bullet`() {
        val notes = releaseNotes("### New\r\n\r\n- **Reopen.** \r\n  The home screen\r\n- Faster\r\n\r\nSee you")

        assertEquals(
            listOf(
                NoteStyle.HEADING to "New",
                NoteStyle.BULLET to "Reopen. The home screen",
                NoteStyle.BULLET to "Faster",
                NoteStyle.TEXT to "See you",
            ),
            notes.map { it.style to it.text.text },
        )
    }

    @Test
    fun `bold is drawn, code and links stay as text`() {
        val note = releaseNotes("- **API.** `GET /help`, see [docs](https://example.com)").single().text

        assertEquals("API. GET /help, see docs", note.text)
        val bold = note.spanStyles.single()
        assertEquals(FontWeight.SemiBold, bold.item.fontWeight)
        assertEquals("API.", note.text.substring(bold.start, bold.end))
    }
}
