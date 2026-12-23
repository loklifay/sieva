package dev.loklifay.sieva.ui.screens.viewer

import android.app.Application
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateItem
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.scan.GalleryAccessCheck
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.ui.theme.SievaTheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp-mdpi")
class ViewerScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val state = MutableStateFlow<ScanState>(ScanState.Idle)
    private val marked = MutableStateFlow(emptySet<Long>())

    private fun copies(ids: Iterable<Long>) = ScanState.Done(
        listOf(
            DuplicateGroup(
                id = 7,
                items = ids.map { id ->
                    val media = MediaItem(id, "content://media/images/$id", "$id.jpg", 100, 10, 10, 0, null)
                    DuplicateItem(media, isBest = id == ids.first())
                },
                matchKind = MatchKind.EXACT,
                similarityPercent = 100,
            ),
        ),
    )

    private fun open(ids: Iterable<Long>, at: Long) {
        state.value = copies(ids)
        val controller = mockk<ScanController> {
            every { state } returns this@ViewerScreenTest.state
            every { selected } returns marked
        }
        val access = mockk<GalleryAccessCheck> { coEvery { dropInaccessible() } returns emptyList() }
        val model = ViewerViewModel(controller, access)
        rule.setContent { SievaTheme { ViewerScreen(groupId = 7, onBack = {}, imageId = at, viewModel = model) } }
    }

    private fun shrinkTo(vararg ids: Long) {
        state.value = copies(ids.toList())
        rule.waitForIdle()
    }

    private fun thumb(id: Long) = rule.onNode(isSelectable() and hasContentDescription("$id.jpg"))

    private fun selectedThumb(): String =
        rule.onNode(isSelectable() and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
            .fetchSemanticsNode().config[SemanticsProperties.ContentDescription].last()

    /** The zoom action's label on the page of photo [id]: "Fit" when zoomed. */
    private fun zoomAction(id: Long) = rule.onNode(
        SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and
            SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("$id.jpg")),
    ).fetchSemanticsNode().config[SemanticsActions.CustomActions].single()

    private fun zoomIn(id: Long) {
        rule.runOnIdle { zoomAction(id).action() }
        assertEquals("Fit", zoomAction(id).label)
    }

    private fun swipeForward() {
        rule.onRoot().performTouchInput { swipeLeft() }
        rule.waitForIdle()
    }

    @Test
    fun `a photo that replaces a removed zoomed one starts unzoomed and can be swiped`() {
        open(1L..4L, at = 2)
        zoomIn(2)
        shrinkTo(1, 3, 4)
        assertEquals("3.jpg", selectedThumb())
        assertEquals("Zoom in", zoomAction(3).label)
        swipeForward()
        assertEquals("4.jpg", selectedThumb())
    }

    @Test
    fun `the current photo keeps its zoom and swipe lock when an earlier copy disappears`() {
        open(1L..5L, at = 4)
        zoomIn(4)
        shrinkTo(1, 3, 4, 5)
        assertEquals("4.jpg", selectedThumb())
        assertEquals("Fit", zoomAction(4).label)
        swipeForward()
        assertEquals("4.jpg", selectedThumb())
    }

    @Test
    fun `swiping goes on from the kept photo after the group shrank`() {
        open(1L..5L, at = 4)
        shrinkTo(1, 4, 5)
        swipeForward()
        assertEquals("5.jpg", selectedThumb())
        swipeForward()
        assertEquals("1.jpg", selectedThumb())
    }

    @Test
    fun `the filmstrip opens at the current copy`() {
        open(1L..30L, at = 30)
        thumb(30).assertIsDisplayed().assertIsSelected()
    }

    @Test
    fun `the filmstrip follows a cyclic page change`() {
        open(1L..30L, at = 30)
        swipeForward()
        thumb(1).assertIsDisplayed().assertIsSelected()
    }

    @Test
    fun `a thumb that grows past the edge is scrolled fully into view`() {
        open(1L..30L, at = 1)
        // 376 dp of strip hold the sixth thumb only while it is 54 dp wide or cut off.
        thumb(6).performClick()
        rule.waitForIdle()
        val strip = rule.onNode(hasScrollToIndexAction() and hasFilmstripThumbs()).fetchSemanticsNode().boundsInRoot
        val bounds = thumb(6).assertIsSelected().fetchSemanticsNode()
        assertEquals(68, bounds.size.width)
        assertEquals(68f, bounds.boundsInRoot.width, 0.5f)
        assertTrue(bounds.boundsInRoot.right <= strip.right)
    }

    private fun hasFilmstripThumbs() = SemanticsMatcher("is the filmstrip") { node ->
        node.children.any { SemanticsProperties.Selected in it.config }
    }

    @Test
    fun `browsing the filmstrip by hand is not undone`() {
        open(1L..30L, at = 1)
        rule.onNode(hasScrollToIndexAction() and hasFilmstripThumbs()).performTouchInput { swipeLeft() }
        rule.waitForIdle()
        thumb(1).assertDoesNotExist()
        marked.value = setOf(20)
        rule.waitForIdle()
        thumb(1).assertDoesNotExist()
    }

    @Test
    fun `a marked best copy off the current page says so and stays unselected`() {
        marked.value = setOf(1)
        open(1L..3L, at = 2)
        val spoken = thumb(1).assertIsNotSelected().fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
        assertEquals(listOf("Marked for deletion, Best in group", "1.jpg"), spoken)
    }

    @Test
    fun `the status of the current copy does not replace its selected state`() {
        open(1L..3L, at = 1)
        val node = thumb(1).fetchSemanticsNode()
        val view = (node.root as ViewRootForTest).view
        val info = checkNotNull(view.accessibilityNodeProvider.createAccessibilityNodeInfo(node.id))
        assertEquals(listOf("Best in group", "1.jpg"), node.config[SemanticsProperties.ContentDescription])
        assertEquals("Selected", info.stateDescription)
    }

    @Test
    fun `the mark for deletion control is a button`() {
        open(1L..3L, at = 2)
        val node = rule.onNodeWithText("Mark for deletion").fetchSemanticsNode()
        assertEquals(Role.Button, node.config[SemanticsProperties.Role])
    }
}
