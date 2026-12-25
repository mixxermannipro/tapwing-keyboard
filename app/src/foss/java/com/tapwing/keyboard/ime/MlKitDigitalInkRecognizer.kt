// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

/**
 * `foss` flavor: no Google ML Kit / Play services dependency, so digital ink
 * recognition is a clean opt-out no-op (Issue #367).
 */
internal object MlKitDigitalInkRecognizer {
    fun create(): StylusInkRecognizer = NoOpStylusInkRecognizer
}
