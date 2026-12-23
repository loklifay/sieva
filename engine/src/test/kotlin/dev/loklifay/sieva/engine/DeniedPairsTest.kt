package dev.loklifay.sieva.engine

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class DeniedPairsTest {
    @Test
    fun `a denied pair stays apart under a newer look-alike`() = runTest {
        val images = listOf(image(1, 1000), image(2, 1000), image(3, 1000))
        val reader = FakeReader(phashes = (1L..3L).associateWith { hashWithBits(0..9) })

        val groups = DuplicateScanner(ListImageSource(images), reader, FakeExclusions(denied = setOf(1L to 2L)))
            .scan(similar90) {}.groups

        assertEquals(listOf(listOf(3L, 2L)), ids(groups))
    }

    @Test
    fun `copies split from a group form their own`() = runTest {
        val images = (1L..5L).map { image(it, 1000) }
        val reader = FakeReader(phashes = (1L..5L).associateWith { hashWithBits(0..9) })
        val denied = setOf(4L to 3L, 4L to 1L)

        for (order in listOf(images, images.reversed())) {
            val groups = DuplicateScanner(ListImageSource(order), reader, FakeExclusions(denied))
                .scan(similar90) {}.groups
            assertEquals(listOf(listOf(5L, 4L, 2L), listOf(3L, 1L)), ids(groups))
        }
    }

    @Test
    fun `an ungrouped newer photo does not push the representative out`() = runTest {
        // 4 is denied against everything it could lead, so 3 leads with 4 ahead of it in scan order.
        val images = (1L..4L).map { image(it, 1000) }
        val reader = FakeReader(phashes = (1L..4L).associateWith { hashWithBits(0..9) })
        val denied = setOf(4L to 3L, 4L to 2L, 4L to 1L)

        val groups = DuplicateScanner(ListImageSource(images), reader, FakeExclusions(denied)).scan(similar90) {}.groups

        assertEquals(listOf(listOf(3L, 2L, 1L)), ids(groups))
    }

    @Test
    fun `pairs are not looked up one by one when nothing is denied`() = runTest {
        val size = 50
        val lookups = AtomicInteger()
        val rules = object : ExclusionRules {
            override val hasDeniedPairs = false
            override fun isPairDenied(a: Long, b: Long): Boolean {
                lookups.incrementAndGet()
                return false
            }
            override fun isGroupHidden(memberIds: List<Long>) = false
        }
        val images = (1L..size).map { image(it, 1000) }
        val reader = FakeReader(phashes = images.associate { it.id to hashWithBits(0..9) })

        assertEquals(1, DuplicateScanner(ListImageSource(images), reader, rules).scan(similar90) {}.groups.size)
        assertTrue(lookups.get() <= size, "${lookups.get()} lookups")
    }
}
