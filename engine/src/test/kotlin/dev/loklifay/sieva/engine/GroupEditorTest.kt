package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateImage
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.engine.model.MatchKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GroupEditorTest {

    private fun image(id: Long, size: Long, width: Int = 100, height: Int = 100) =
        GalleryImage(id, "id://$id", "$id.jpg", size, width, height, 0, null)

    private fun group(kind: MatchKind, vararg images: Pair<GalleryImage, Boolean>) =
        DuplicateGroup(1, images.map { DuplicateImage(it.first, it.second) }, kind, 100)

    @Test
    fun `deleting one of three leaves a two-copy group`() {
        val g = group(
            MatchKind.SIMILAR,
            image(1, 1000) to false,
            image(2, 2000) to false,
            image(3, 3000, width = 200, height = 200) to true,
        )

        val result = GroupEditor.removing(listOf(g), setOf(1L))

        assertEquals(1, result.size)
        assertEquals(2, result.first().images.size)
        assertEquals(setOf(2L, 3L), result.first().images.map { it.image.id }.toSet())
    }

    @Test
    fun `a group drops when fewer than two copies remain`() {
        val g = group(
            MatchKind.EXACT,
            image(1, 1000) to true,
            image(2, 1000) to false,
        )

        assertTrue(GroupEditor.removing(listOf(g), setOf(2L)).isEmpty())
    }

    @Test
    fun `removing the best re-picks a best among survivors`() {
        val g = group(
            MatchKind.SIMILAR,
            image(1, 1000, width = 100, height = 100) to false,
            image(2, 1000, width = 200, height = 200) to false,
            image(3, 1000, width = 400, height = 400) to true,
        )

        val result = GroupEditor.removing(listOf(g), setOf(3L))

        assertEquals(2, result.first().images.size)
        assertEquals(2L, result.first().images.first { it.isBest }.image.id)
    }

    @Test
    fun `a group the deletion does not touch is the same instance`() {
        val untouched = group(MatchKind.EXACT, image(1, 1000) to true, image(2, 1000) to false)
        val touched = group(MatchKind.EXACT, image(3, 1000) to true, image(4, 1000) to false, image(5, 1000) to false)

        val result = GroupEditor.removing(listOf(untouched, touched), setOf(5L))

        assertSame(untouched, result[0])
        assertEquals(listOf(3L, 4L), result[1].images.map { it.image.id })
    }
}
