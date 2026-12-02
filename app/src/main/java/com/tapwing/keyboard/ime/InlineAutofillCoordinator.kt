// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.util.Size
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.tapwing.keyboard.R

private const val MAX_INLINE_SUGGESTIONS = 6

/**
 * Coordinates Android 11+ Inline Autofill suggestion requests, styling, and view inflation.
 */
class InlineAutofillCoordinator {

    var inlineAutofillViews by mutableStateOf<List<View>>(emptyList())
        private set

    private var inlineRequestGeneration = 0

    fun clear() {
        inlineRequestGeneration++
        inlineAutofillViews = emptyList()
    }

    // ViewStyle.BaseBuilder carries a library restriction annotation in androidx.autofill 1.3.0
    // even though ViewStyle.Builder is the documented public builder API for IME inline chips.
    @SuppressLint("RestrictedApi")
    @RequiresApi(Build.VERSION_CODES.R)
    fun createRequest(
        context: Context,
        enabled: Boolean,
        isDark: Boolean,
        @Suppress("UNUSED_PARAMETER") uiExtras: Bundle
    ): InlineSuggestionsRequest? {
        if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null
        }
        val res = context.resources
        val density = res.displayMetrics.density
        val minW = (36f * density).toInt()
        val minH = (36f * density).toInt()
        val maxW = (res.configuration.screenWidthDp - 88).coerceIn(96, 280).let { (it * density).toInt() }
        val maxH = (40f * density).toInt()

        val chipDrawable = if (isDark) R.drawable.bg_autofill_chip_dark else R.drawable.bg_autofill_chip_light
        val titleColor = if (isDark) 0xFFF1F3F4.toInt() else 0xFF1F1F1F.toInt()
        val subtitleColor = if (isDark) 0xFF9AA0A6.toInt() else 0xFF5F6368.toInt()
        val padH = (12f * density).toInt()
        val padV = (4f * density).toInt()
        val marginH = (3f * density).toInt()
        val marginV = (2f * density).toInt()

        val style = InlineSuggestionUi.newStyleBuilder()
            .setChipStyle(
                ViewStyle.Builder()
                    .setBackground(Icon.createWithResource(context, chipDrawable))
                    .setPadding(padH, padV, padH, padV)
                    .setLayoutMargin(marginH, marginV, marginH, marginV)
                    .build()
            )
            .setTitleStyle(
                TextViewStyle.Builder()
                    .setTextColor(titleColor)
                    .setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    .build()
            )
            .setSubtitleStyle(
                TextViewStyle.Builder()
                    .setTextColor(subtitleColor)
                    .setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    .build()
            )
            .setStartIconStyle(
                ImageViewStyle.Builder()
                    .setMaxWidth((20f * density).toInt())
                    .setMaxHeight((20f * density).toInt())
                    .setLayoutMargin(0, 0, (6f * density).toInt(), 0)
                    .build()
            )
            .setEndIconStyle(
                ImageViewStyle.Builder()
                    .setMaxWidth((16f * density).toInt())
                    .setMaxHeight((16f * density).toInt())
                    .setLayoutMargin((6f * density).toInt(), 0, 0, 0)
                    .build()
            )
            .setSingleIconChipStyle(
                ViewStyle.Builder()
                    .setBackground(Icon.createWithResource(context, chipDrawable))
                    .setPadding((8f * density).toInt(), padV, (8f * density).toInt(), padV)
                    .setLayoutMargin(marginH, marginV, marginH, marginV)
                    .build()
            )
            .setSingleIconChipIconStyle(
                ImageViewStyle.Builder()
                    .setMaxWidth((20f * density).toInt())
                    .setMaxHeight((20f * density).toInt())
                    .build()
            )
            .build()

        val stylesBundle = UiVersions.newStylesBuilder()
            .addStyle(style)
            .build()

        val chipSpec = InlinePresentationSpec.Builder(Size(minW, minH), Size(maxW, maxH))
            .setStyle(stylesBundle)
            .build()
        return InlineSuggestionsRequest.Builder(listOf(chipSpec))
            .setMaxSuggestionCount(MAX_INLINE_SUGGESTIONS)
            .setSupportedLocales(LocaleList.getDefault())
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setInlineTooltipPresentationSpec(chipSpec)
                }
            }.build()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleResponse(
        context: Context,
        response: InlineSuggestionsResponse,
        isEnabled: () -> Boolean,
        hasConnection: Boolean
    ): Boolean {
        clear()
        if (!isEnabled() || !hasConnection) return false
        val suggestions = response.inlineSuggestions
            .sortedByDescending { it.info.isPinned }
            .take(MAX_INLINE_SUGGESTIONS)
        if (suggestions.isEmpty()) return false

        val generation = inlineRequestGeneration
        val executor = ContextCompat.getMainExecutor(context)
        val rendered = arrayOfNulls<View>(suggestions.size)
        var requested = 0
        suggestions.forEachIndexed { index, suggestion ->
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            // InlineContentView's default surface order is required for provider touch events.
            val request = runCatching {
                suggestion.inflate(context, Size(wrap, wrap), executor) { view ->
                    if (generation == inlineRequestGeneration && isEnabled() && view != null) {
                        rendered[index] = view
                        inlineAutofillViews = rendered.filterNotNull()
                    }
                }
            }
            if (request.isSuccess) requested++
        }
        return requested > 0
    }
}
