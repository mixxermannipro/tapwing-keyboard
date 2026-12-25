// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

/**
 * Compile-time capabilities of the `foss` distribution (Issue #326).
 * The foss manifest declares neither INTERNET nor ACCESS_NETWORK_STATE, so
 * cloud providers, the API-key vault and in-app downloads are switched off;
 * models and dictionaries come in through the local SAF import instead
 * (`LocalModelManager.importModelFromUri`).
 */
object DistributionCapabilities {
    const val CLOUD_ENABLED: Boolean = false
    const val IN_APP_DOWNLOADS_ENABLED: Boolean = false

    /** Whether Google ML Kit / Play services code is linked into this build. */
    const val INCLUDES_GOOGLE_ML_KIT: Boolean = false
}
