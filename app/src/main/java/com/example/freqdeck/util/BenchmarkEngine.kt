package com.example.freqdeck.util

import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Multi-threaded or single-threaded CPU compute stress engine.
 * Single-core mode runs at high thread priority so Qualcomm's WALT/EAS scheduler
 * up-migrates the hot thread onto the Prime cluster (e.g. policy6) to verify peak boost clocks.
 */
class CpuBenchmarkRunner {

    private val completedOps = AtomicLong(0L)
    private var workerJobs: List<Job> = emptyList()

    @Volatile
    private var blackhole: Double = 0.0

    fun start(
        scope: CoroutineScope,
        threadCount: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
    ) {
        stop()
        completedOps.set(0L)
        val count = threadCount.coerceAtLeast(1)

        workerJobs = (0 until count).map { workerIdx ->
            scope.launch(Dispatchers.Default) {
                if (count == 1) {
                    runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY) }
                }

                var acc = 1.0001 + workerIdx * 0.137
                var intAcc = 0x9E3779B9L + workerIdx
                val chunkOps = 4096L

                while (isActive) {
                    var i = 0
                    while (i < 512) {
                        val s = sin(acc)
                        val c = cos(acc)
                        acc = sqrt(s * s + c * c + 1.25) + (intAcc and 0xFFL) * 0.00001
                        intAcc = (intAcc * 6364136223846793005L) + 1442695040888963407L
                        i++
                    }
                    completedOps.addAndGet(chunkOps)
                }
                blackhole = acc + (intAcc and 0xFFL)
            }
        }
    }

    fun getTotalOps(): Long = completedOps.get()

    fun stop() {
        workerJobs.forEach { it.cancel() }
        workerJobs = emptyList()
    }
}
