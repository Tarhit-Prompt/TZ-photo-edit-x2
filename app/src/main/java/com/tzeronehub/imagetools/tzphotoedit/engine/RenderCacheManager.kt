package com.tzeronehub.imagetools.tzphotoedit.engine

import android.os.Handler
import android.os.Looper
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

/**
 * Coordinates background rendering, image decoding, and interactive-drag vs settled-resolution switching
 * so heavy 3D extrusions, blurs, embosses, and modal thumbnails never block the main UI thread.
 */
object RenderCacheManager {

    private val workerId = AtomicInteger(1)

    val renderExecutor: ExecutorService = Executors.newFixedThreadPool(
        Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
        ThreadFactory { r ->
            Thread(r, "tz-render-${workerId.getAndIncrement()}").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
    )

    val ioExecutor: ExecutorService = Executors.newFixedThreadPool(
        2,
        ThreadFactory { r ->
            Thread(r, "tz-io-${workerId.getAndIncrement()}").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val inFlightKeys: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val frameListeners = CopyOnWriteArraySet<() -> Unit>()

    @Volatile
    var isInteractiveDrag: Boolean = false
        private set

    @Volatile
    private var settleRunnable: Runnable? = null

    fun setInteractiveDrag(active: Boolean) {
        settleRunnable?.let { mainHandler.removeCallbacks(it) }
        settleRunnable = null
        if (active) {
            if (!isInteractiveDrag) {
                isInteractiveDrag = true
            }
        } else if (isInteractiveDrag) {
            // Short grace delay before firing final crisp settled pass so multi-slider drags don't thrash
            val r = Runnable {
                isInteractiveDrag = false
                settleRunnable = null
                notifyAsyncFrameReady()
            }
            settleRunnable = r
            mainHandler.postDelayed(r, 45L)
        }
    }

    fun endInteractiveDragImmediate() {
        settleRunnable?.let { mainHandler.removeCallbacks(it) }
        settleRunnable = null
        if (isInteractiveDrag) {
            isInteractiveDrag = false
            notifyAsyncFrameReady()
        }
    }

    fun addAsyncFrameListener(listener: () -> Unit) {
        frameListeners.add(listener)
    }

    fun removeAsyncFrameListener(listener: () -> Unit) {
        frameListeners.remove(listener)
    }

    fun notifyAsyncFrameReady() {
        for (l in frameListeners) {
            runCatching { l() }
        }
    }

    fun isTaskInFlight(taskKey: String): Boolean = taskKey in inFlightKeys

    /**
     * Submits a deduplicated background render/decode task keyed by [taskKey].
     * Once complete, invokes [notifyAsyncFrameReady] if [invalidateOnDone] is true.
     */
    fun submitAsyncTask(
        taskKey: String,
        invalidateOnDone: Boolean = true,
        work: () -> Unit
    ) {
        if (!inFlightKeys.add(taskKey)) return
        runCatching {
            renderExecutor.execute {
                try {
                    work()
                } catch (_: OutOfMemoryError) {
                    System.gc()
                } catch (_: Throwable) {
                } finally {
                    inFlightKeys.remove(taskKey)
                    if (invalidateOnDone) {
                        notifyAsyncFrameReady()
                    }
                }
            }
        }.onFailure {
            inFlightKeys.remove(taskKey)
        }
    }

    fun postMain(runnable: Runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run()
        } else {
            mainHandler.post(runnable)
        }
    }
}
