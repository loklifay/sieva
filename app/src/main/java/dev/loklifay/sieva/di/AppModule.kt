package dev.loklifay.sieva.di

import android.content.Context
import dev.loklifay.sieva.data.cache.CachingContentReader
import dev.loklifay.sieva.data.cache.ExclusionStores
import dev.loklifay.sieva.data.cache.ScanCaches
import dev.loklifay.sieva.data.media.ByteComparer
import dev.loklifay.sieva.data.media.CurrentFiles
import dev.loklifay.sieva.data.media.GalleryIds
import dev.loklifay.sieva.data.media.MediaStoreByteComparer
import dev.loklifay.sieva.data.media.MediaStoreContentReader
import dev.loklifay.sieva.data.media.MediaStoreSource
import dev.loklifay.sieva.data.media.PhotoDeleter
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.DuplicateScanner
import dev.loklifay.sieva.engine.MediaSource
import dev.loklifay.sieva.engine.ContentReader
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
    fun mediaStoreSource(@ApplicationContext context: Context): MediaStoreSource =
        MediaStoreSource(context)

    @Provides
    fun mediaSource(source: MediaStoreSource): MediaSource = source

    @Provides
    fun galleryIds(source: MediaStoreSource): GalleryIds = source

    @Provides
    fun currentFiles(source: MediaStoreSource): CurrentFiles = source

    @Provides
    fun byteComparer(@ApplicationContext context: Context): ByteComparer = MediaStoreByteComparer(context)

    @Provides
    @Singleton
    fun scanCaches(@ApplicationContext context: Context): ScanCaches = ScanCaches(context.filesDir)

    @Provides
    @Singleton
    fun exclusionStores(@ApplicationContext context: Context): ExclusionStores =
        ExclusionStores(context.filesDir)

    @Provides
    @Singleton
    fun contentReader(@ApplicationContext context: Context, caches: ScanCaches): ContentReader =
        CachingContentReader(MediaStoreContentReader(context), caches)

    @Provides
    @Singleton
    fun duplicateScanner(
        source: MediaSource,
        reader: ContentReader,
        exclusions: ExclusionStores,
    ): DuplicateScanner = DuplicateScanner(source, reader, exclusions)

    @Provides
    @Singleton
    fun photoDeleter(@ApplicationContext context: Context): PhotoDeleter = PhotoDeleter(context)
}
