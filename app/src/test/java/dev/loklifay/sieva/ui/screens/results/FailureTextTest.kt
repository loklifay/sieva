package dev.loklifay.sieva.ui.screens.results

import dev.loklifay.sieva.scan.DeleteEnd
import dev.loklifay.sieva.scan.DeletionState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class FailureTextTest {
    private fun text(end: DeleteEnd, remaining: Int, unreadable: Int) =
        failureText(RuntimeEnvironment.getApplication().resources, DeletionState.Failed(1, end, remaining, unreadable))

    @Test
    fun `refused and unreadable files are counted apart`() {
        assertEquals("2 files couldn't be deleted.", text(DeleteEnd.REFUSED, 2, 0))
        assertEquals("1 file couldn't be checked, so it wasn't deleted.", text(DeleteEnd.UNREADABLE, 1, 1))
        assertEquals(
            "1 file couldn't be deleted. 2 files couldn't be checked, so they weren't deleted.",
            text(DeleteEnd.REFUSED, 3, 2),
        )
    }
}
