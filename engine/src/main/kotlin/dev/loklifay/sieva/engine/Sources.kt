package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.GalleryImage

/** The scanner's list of images. */
interface GalleryImageSource {
    /** Images of at least [minSizeBytes], in no particular order. */
    suspend fun images(minSizeBytes: Long): List<GalleryImage>

    suspend fun albums(): List<GalleryAlbum>

    /** Which of [ids] are favourites now. Empty where the platform has no favourites. */
    suspend fun favoriteIds(ids: Collection<Long>): Set<Long>
}

/** Reads image content for the scanner. Every method returns null when the image cannot be read. */
interface ImageContentReader {
    /** Hex digest of the original bytes. */
    suspend fun contentHash(image: GalleryImage): String?

    /** Perceptual hash of the decoded image with EXIF orientation applied. */
    suspend fun perceptualHash(image: GalleryImage): PerceptualHash?

    /** Digest of the decoded pixels. */
    suspend fun pixelDigest(image: GalleryImage): String?

    /** Colour histogram of [ColorHistogram.SIZE] bins, null by default for readers without colour support. */
    suspend fun colorHistogram(image: GalleryImage): IntArray? = null
}
