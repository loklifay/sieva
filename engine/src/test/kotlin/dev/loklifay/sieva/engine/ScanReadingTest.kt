package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.ScanPhase
import dev.loklifay.sieva.engine.model.ScanProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class ScanReadingTest {
    @Test
    fun `the first pixel check does not hold the progress for the rest of the comparison`() = runTest {
        val count = 64
        val images = (1L..count).map { image(it, 1000) }
        // The two newest photos match and are checked first. The rest are far from each other.
        val random = Random(5)
        val hashes = images.associate { photo ->
            photo.id to when {
                photo.id >= count - 1 -> hashWithBits(0..9)
                else -> PerceptualHash(LongArray(PerceptualHash.WORDS) { random.nextLong() })
            }
        }
        val seen = ConcurrentLinkedQueue<ScanProgress>()

        DuplicateScanner(ListImageSource(images), FakeReader(phashes = hashes)).scan(similar90) { seen += it }

        val comparing = seen.filter { it.phase == ScanPhase.COMPARING || it.phase == ScanPhase.VERIFYING }
        assertTrue(comparing.any { it.phase == ScanPhase.VERIFYING })
        assertTrue(comparing.all { it.total == count }, "$comparing")
        val overall = comparing.map { it.overallFraction() }
        assertEquals(overall.sorted(), overall)
        assertTrue(overall.first() < overall.last())
    }

    @Test
    fun `reading keeps the scan order whatever finishes first`() = runTest {
        val slowFirst = object : ContentReader by FakeReader() {
            override suspend fun perceptualHash(image: MediaItem): PerceptualHash {
                delay(image.id * HASH_DELAY_MS)
                return hashWithBits(0..9)
            }
        }
        val scanner = DuplicateScanner(
            ListImageSource((1L..6L).map { image(it, 1000) }),
            slowFirst,
            parallelism = 3,
            cpuDispatcher = StandardTestDispatcher(testScheduler),
        )

        assertEquals(listOf(listOf(6L, 5L, 4L, 3L, 2L, 1L)), ids(scanner.scan(similar90) {}.groups))
    }

    @Test
    fun `the first failed read ends the scan and stops the other readers`() = runTest {
        val finished = ConcurrentLinkedQueue<Long>()
        val failing = object : ContentReader by FakeReader() {
            override suspend fun perceptualHash(image: MediaItem): PerceptualHash? {
                delay(HASH_DELAY_MS)
                check(image.id != 6L) { "broken" }
                delay(HASH_DELAY_MS)
                finished += image.id
                return null
            }
        }
        val scanner = DuplicateScanner(
            ListImageSource((1L..6L).map { image(it, 1000) }),
            failing,
            parallelism = 2,
            cpuDispatcher = StandardTestDispatcher(testScheduler),
        )

        val failure = runCatching { scanner.scan(similar90) {} }.exceptionOrNull()

        assertEquals("broken", failure?.message)
        assertTrue(failure is IllegalStateException && failure !is CancellationException)
        assertTrue(finished.isEmpty())
    }

    @Test
    fun `a cancelled scan stops reading photos that never suspend`() = runTest {
        val reads = AtomicInteger()
        val scan = launch(start = CoroutineStart.LAZY) {
            val job = coroutineContext.job
            val cached = object : ContentReader by FakeReader() {
                override suspend fun perceptualHash(image: MediaItem): PerceptualHash? {
                    if (reads.incrementAndGet() == 3) job.cancel()
                    return null
                }
            }
            val images = (1L..100L).map { image(it, 1000) }
            val dispatcher = StandardTestDispatcher(testScheduler)
            DuplicateScanner(ListImageSource(images), cached, parallelism = 1, cpuDispatcher = dispatcher)
                .scan(similar90) {}
        }
        scan.join()

        assertTrue(scan.isCancelled)
        assertEquals(3, reads.get())
    }

    @Test
    fun `colour histograms announce their own count within the hashing phase`() = runTest {
        val seen = ConcurrentLinkedQueue<ScanProgress>()
        val images = listOf(image(1, 1000), image(2, 1000))
        val reader = FakeReader(phashes = mapOf(1L to hashWithBits(0..9), 2L to hashWithBits(0..9)))
        DuplicateScanner(ListImageSource(images), reader, parallelism = 1)
            .scan(similar90, colorGate = true) { seen += it }

        val hashing = seen.filter { it.phase == ScanPhase.HASHING }
        assertEquals(listOf(0, 2, 0, 2), hashing.map { it.current })
        assertEquals(listOf(0f, 0.5f, 0.5f, 1f), hashing.map { it.fraction })
    }

    private companion object {
        const val HASH_DELAY_MS = 1_000L
    }
}
