package io.github.ajilis.skyr.llm

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** the big cores of a typical phone; more threads than that only fight over the little ones */
fun defaultThreads() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

/**
 * Runs one blocking native call; if the coroutine is cancelled meanwhile, the abort flag stops the engine at its next
 * step. The flag is freed only once the native call has returned.
 */
internal suspend fun <T> stoppable(block: (abort: Long) -> T): T {
    val abort = NativeLlm.newAbort()
    try {
        return coroutineScope {
            // runs on another thread of the IO pool while this one is inside native code
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { NativeLlm.raiseAbort(abort) }
            }
            try {
                block(abort)
            } catch (e: Exception) {
                // stopped on purpose: a cancellation, not a failure of the model
                currentCoroutineContext().ensureActive()
                throw e
            } finally {
                watcher.cancel()
            }
        }
    } finally {
        NativeLlm.freeAbort(abort)
    }
}
