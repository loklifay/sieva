package dev.loklifay.sieva.scan

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.util.GalleryAccess
import dev.loklifay.sieva.util.GalleryPermission
import javax.inject.Inject

/** What [ScanController] and [DeletionCoordinator] need from Android. A seam for JVM tests. */
interface ScanHost {
    /** Starts the foreground service for a running scan. */
    fun startService()

    fun galleryAccess(kind: MediaKind): GalleryAccess

    /** The runtime permission deleting still needs, or null when none is missing. */
    fun missingDeletePermission(): String?
}

class AndroidScanHost @Inject constructor(@ApplicationContext private val context: Context) : ScanHost {
    override fun startService() = ScanService.start(context)

    override fun galleryAccess(kind: MediaKind): GalleryAccess = GalleryPermission.access(context, kind)

    override fun missingDeletePermission(): String? = GalleryPermission.missingForDelete(context)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ScanModule {
    @Binds
    abstract fun scanHost(host: AndroidScanHost): ScanHost
}
