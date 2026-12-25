// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

/**
 * Shared timeout constants for cloud voice/text fallback calls.
 *
 * The unused `FailoverRouter` orchestration class was removed (#317) because
 * active routing and cooldown handling are implemented directly by
 * `VoicePipelinePolicy`, `CloudRateLimitTracker`, `CloudDictation`, and
 * `WritingToolsEngine`. [DEFAULT_CLOUD_CLEANUP_TIMEOUT_MS] remains actively
 * referenced by `WritingToolsEngine`.
 */
object FailoverRouter {
    /** Hard timeout for one cloud cleanup attempt (spec default: 3.5 s). */
    const val DEFAULT_CLOUD_CLEANUP_TIMEOUT_MS = 3_500L
}
