package dev.loklifay.sieva.scan

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ScanServiceStartTest {
    private val app = RuntimeEnvironment.getApplication()
    private val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Test
    fun `a refused start still removes the previous result notification`() {
        val previous = Notification.Builder(app, "scan_result").setSmallIcon(android.R.drawable.ic_menu_search).build()
        app.getSystemService(NotificationManager::class.java).notify(ScanService.RESULT_ID, previous)
        assertEquals(1, notifications.size())
        val context = RefusingContext(app)

        ScanService.start(context)

        assertEquals(1, context.refused)
        assertEquals(0, notifications.size())
    }

    private class RefusingContext(base: Context) : ContextWrapper(base) {
        var refused = 0

        override fun startForegroundService(service: Intent?): ComponentName? {
            refused++
            throw IllegalStateException("background start not allowed")
        }
    }
}
