package dev.loklifay.sieva.data.cache

import dev.loklifay.sieva.data.media.MediaContentReader
import dev.loklifay.sieva.engine.ContentReader
import dev.loklifay.sieva.engine.FrameSignature
import dev.loklifay.sieva.engine.PerceptualHash
import dev.loklifay.sieva.engine.model.MediaItem

/**
 * Serves hashes from the [ScanCaches] and falls back to [delegate].
 * Null results are not cached, so a failed read is retried.
 */
class CachingContentReader(
    private val delegate: MediaContentReader,
    private val caches: ScanCaches,
) : ContentReader {

    /** The digest of a redacted copy is not cached: it differs from the digest of the original bytes. */
    override suspend fun contentHash(item: MediaItem, onBytes: (Long) -> Unit): String? {
        val cache = caches.of(item.kind)
        cache.getContentHash(item)?.let { return it }
        val digest = delegate.contentDigest(item, onBytes) ?: return null
        if (digest.original) cache.putContentHash(item, digest.hex)
        return digest.hex
    }

    override suspend fun perceptualHash(image: MediaItem): PerceptualHash? =
        cached(image, ScanCache::getPerceptualHash, ScanCache::putPerceptualHash, delegate::perceptualHash)

    override suspend fun pixelDigest(image: MediaItem): String? =
        cached(image, ScanCache::getPixelDigest, ScanCache::putPixelDigest, delegate::pixelDigest)

    override suspend fun colorHistogram(image: MediaItem): IntArray? =
        cached(image, ScanCache::getColorHistogram, ScanCache::putColorHistogram, delegate::colorHistogram)

    override suspend fun frameSignature(video: MediaItem): FrameSignature? =
        cached(video, ScanCache::getFrameSignature, ScanCache::putFrameSignature, delegate::frameSignature)

    private suspend fun <T : Any> cached(
        item: MediaItem,
        get: ScanCache.(MediaItem) -> T?,
        put: ScanCache.(MediaItem, T) -> Unit,
        read: suspend (MediaItem) -> T?,
    ): T? {
        val cache = caches.of(item.kind)
        return cache.get(item) ?: read(item)?.also { cache.put(item, it) }
    }
}
