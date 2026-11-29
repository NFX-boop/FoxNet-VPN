package com.foxnet.app.ui.perappvpn

import java.io.Closeable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * One FIFO worker for app-rule reads and writes across screen/ViewModel instances.
 * A queued save is not cancelled when the user leaves the screen.
 */
internal class AppRuleWriteQueue(
    private val executor: ExecutorService = Executors.newSingleThreadExecutor(),
) : Closeable {
    val dispatcher = executor.asCoroutineDispatcher()

    fun enqueue(write: () -> Unit, completed: (Boolean) -> Unit) {
        executor.execute {
            val success = try {
                write()
                true
            } catch (_: Exception) {
                false
            }
            completed(success)
        }
    }

    override fun close() { dispatcher.close() }
}
