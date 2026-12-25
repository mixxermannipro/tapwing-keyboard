// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

/**
 * Compile-time capabilities of the `play` distribution (Issue #326).
 * The foss twin of this file turns every network-backed feature off.
 */
object DistributionCapabilities {
    /** Cloud API providers, API-key vault and cloud dictation. */
    const val CLOUD_ENABLED: Boolean = true

    /** In-app model / dictionary-pack downloads over the network. */
    const val IN_APP_DOWNLOADS_ENABLED: Boolean = true

    /** Whether Google ML Kit / Play services code is linked into this build. */
    const val INCLUDES_GOOGLE_ML_KIT: Boolean = true
}
