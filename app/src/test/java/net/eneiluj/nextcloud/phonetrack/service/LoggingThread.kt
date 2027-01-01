package net.eneiluj.nextcloud.phonetrack.service

import android.os.Handler
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowLooper

/** The looper of [service]'s logging thread, or null before it starts or once it has stopped. */
internal fun loggingLooper(service: ServiceController<LoggerService>?): Looper? = service?.get()?.let { logger ->
    val handler = LoggerService::class.java.getDeclaredField("handler").apply { isAccessible = true }.get(logger) as? Handler
    handler?.looper?.takeIf { it.thread.isAlive }
}

/**
 * Waits until [service]'s logging thread and the main thread have nothing left to do at this
 * time. Call it before moving the clock on: work still running on the logging thread would
 * otherwise see the later time.
 */
internal fun settle(service: ServiceController<LoggerService>?) {
    repeat(3) {
        loggingLooper(service)?.let { shadowOf(it).idle() }
        ShadowLooper.idleMainLooper()
    }
}
