package dev.loklifay.sieva.scan

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.loklifay.sieva.util.GalleryAccess
import dev.loklifay.sieva.util.GalleryPermission
import javax.inject.Inject

/** What [ScanController] needs from Android. A seam for JVM tests. */
interface ScanHost {
    /** Starts the foreground service for a running scan. */
    fun startService()

    fun galleryAccess(): GalleryAccess
}

class AndroidScanHost @Inject constructor(@ApplicationContext private val context: Context) : ScanHost {
    override fun startService() = ScanService.start(context)

    override fun galleryAccess(): GalleryAccess = GalleryPermission.access(context)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ScanModule {
    @Binds
    abstract fun scanHost(host: AndroidScanHost): ScanHost
}
