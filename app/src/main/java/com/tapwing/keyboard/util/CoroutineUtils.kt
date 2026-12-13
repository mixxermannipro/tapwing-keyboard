// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.util

import kotlinx.coroutines.CancellationException

/**
 * Executes [block] like [kotlin.runCatching], but always rethrows [CancellationException]
 * so Kotlin structured concurrency cancellation is never silently swallowed.
 */
internal inline fun <R> runCatchingCancellable(block: () -> R): Result<R> = try {
    Result.success(block())
} catch (ce: CancellationException) {
    throw ce
} catch (t: Throwable) {
    Result.failure(t)
}
