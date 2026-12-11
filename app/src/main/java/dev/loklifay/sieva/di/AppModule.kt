package dev.loklifay.sieva.di

import android.content.Context
import dev.loklifay.sieva.data.cache.CachingContentReader
import dev.loklifay.sieva.data.cache.DuplicateExclusions
import dev.loklifay.sieva.data.cache.ScanCache
import dev.loklifay.sieva.data.media.GalleryIds
import dev.loklifay.sieva.data.media.MediaStoreContentReader
import dev.loklifay.sieva.data.media.MediaStoreImageSource
import dev.loklifay.sieva.data.media.PhotoDeleter
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.DuplicateScanner
import dev.loklifay.sieva.engine.GalleryImageSource
import dev.loklifay.sieva.engine.ImageContentReader
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun settingsRepository(@ApplicationContext context: Context): SettingsRepository =
        SettingsRepository(context)

    @Provides
    @Singleton
    fun mediaStoreImageSource(@ApplicationContext context: Context): MediaStoreImageSource =
        MediaStoreImageSource(context)

    @Provides
    fun galleryImageSource(source: MediaStoreImageSource): GalleryImageSource = source

    @Provides
    fun galleryIds(source: MediaStoreImageSource): GalleryIds = source

    @Provides
    @Singleton
    fun scanCache(@ApplicationContext context: Context): ScanCache = ScanCache(context.filesDir)

    @Provides
    @Singleton
    fun duplicateExclusions(@ApplicationContext context: Context): DuplicateExclusions =
        DuplicateExclusions(context.filesDir)

    @Provides
    @Singleton
    fun imageContentReader(@ApplicationContext context: Context, cache: ScanCache): ImageContentReader =
        CachingContentReader(MediaStoreContentReader(context), cache)

    @Provides
    @Singleton
    fun duplicateScanner(
        source: GalleryImageSource,
        reader: ImageContentReader,
        exclusions: DuplicateExclusions,
    ): DuplicateScanner = DuplicateScanner(source, reader, exclusions)

    @Provides
    @Singleton
    fun photoDeleter(@ApplicationContext context: Context): PhotoDeleter = PhotoDeleter(context)
}
