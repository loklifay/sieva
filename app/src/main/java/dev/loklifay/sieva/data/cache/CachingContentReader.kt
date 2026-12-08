package dev.loklifay.sieva.data.cache

import dev.loklifay.sieva.engine.ImageContentReader
import dev.loklifay.sieva.engine.PerceptualHash
import dev.loklifay.sieva.engine.model.GalleryImage

/**
 * Serves hashes from [ScanCache] and falls back to [delegate].
 * Null results are not cached, so a failed read is retried.
 */
class CachingContentReader(
    private val delegate: ImageContentReader,
    private val cache: ScanCache,
) : ImageContentReader {

    override suspend fun contentHash(image: GalleryImage): String? =
        cache.getContentHash(image) ?: delegate.contentHash(image)?.also { cache.putContentHash(image, it) }

    override suspend fun perceptualHash(image: GalleryImage): PerceptualHash? =
        cache.getPerceptualHash(image) ?: delegate.perceptualHash(image)?.also { cache.putPerceptualHash(image, it) }

    override suspend fun pixelDigest(image: GalleryImage): String? =
        cache.getPixelDigest(image) ?: delegate.pixelDigest(image)?.also { cache.putPixelDigest(image, it) }

    override suspend fun colorHistogram(image: GalleryImage): IntArray? =
        cache.getColorHistogram(image) ?: delegate.colorHistogram(image)?.also { cache.putColorHistogram(image, it) }
}
