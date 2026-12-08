package dev.loklifay.sieva.ui.components

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateImage
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.ui.theme.SievaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GroupCardItemsTest {
    @get:Rule
    val rule = createComposeRule()

    private fun group(count: Int) = DuplicateGroup(
        id = 1,
        images = List(count) { i ->
            DuplicateImage(
                image = GalleryImage(
                    id = i.toLong(),
                    uri = "content://media/external/images/media/$i",
                    displayName = "img$i.jpg",
                    sizeBytes = 1_000L,
                    width = 100,
                    height = 100,
                    dateModifiedSeconds = 0L,
                    bucketName = null,
                ),
                isBest = i == 0,
            )
        },
        matchKind = MatchKind.EXACT,
        similarityPercent = 100,
    )

    @Test
    fun `a group of 500 copies composes only the visible rows`() {
        val group = group(500)
        rule.setContent {
            SievaTheme {
                LazyColumn {
                    groupCardItems(
                        group = group,
                        selectedIds = emptySet(),
                        onToggle = {},
                        onOpen = { _, _ -> },
                        onKeepNewest = {},
                        onKeepOldest = {},
                        onHide = {},
                        onNotDuplicate = {},
                        spacedFromPrevious = false,
                    )
                }
            }
        }
        rule.waitForIdle()
        val tiles = rule.onAllNodesWithTag(DUPLICATE_TILE_TAG).fetchSemanticsNodes().size
        assertTrue("composed $tiles tiles", tiles in 1..60)
    }
}
