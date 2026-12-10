// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Height
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.QuickBarAction
import com.tapwing.keyboard.data.TapwingPrefs

fun QuickBarAction.icon(): ImageVector = when (this) {
    QuickBarAction.WRITING_TOOLS -> Icons.Rounded.AutoAwesome
    QuickBarAction.CLIPBOARD -> Icons.Rounded.ContentPaste
    QuickBarAction.TEXT_EDIT -> Icons.Rounded.OpenWith
    QuickBarAction.SCAN_TEXT -> Icons.Rounded.DocumentScanner
    QuickBarAction.SETTINGS -> Icons.Rounded.Settings
    QuickBarAction.RESIZE -> Icons.Rounded.Height
    QuickBarAction.EMOJI -> Icons.Rounded.EmojiEmotions
    QuickBarAction.ONE_HANDED -> Icons.Rounded.PhoneAndroid
    QuickBarAction.INCOGNITO -> Icons.Rounded.VisibilityOff
    QuickBarAction.QUICK_SEARCH -> Icons.Rounded.Search
    QuickBarAction.APPLE_MODE -> Icons.Rounded.Smartphone
    QuickBarAction.LANGUAGE -> Icons.Rounded.Language
    QuickBarAction.UNDO -> Icons.AutoMirrored.Rounded.Undo
    QuickBarAction.SNIPPETS -> Icons.Rounded.Description
    QuickBarAction.TRANSLATE -> Icons.Rounded.Translate
}

@Composable
fun QuickBarAction.shortLabel(prefs: TapwingPrefs): String = when (this) {
    QuickBarAction.WRITING_TOOLS -> stringResource(R.string.qb_short_writing)
    QuickBarAction.CLIPBOARD -> stringResource(R.string.qb_short_clipboard)
    QuickBarAction.TEXT_EDIT -> stringResource(R.string.qb_short_text_edit)
    QuickBarAction.SCAN_TEXT -> stringResource(R.string.qb_short_scan_ocr)
    QuickBarAction.SETTINGS -> stringResource(R.string.qb_short_settings)
    QuickBarAction.RESIZE -> stringResource(R.string.qb_short_resize)
    QuickBarAction.EMOJI -> "Emoji"
    QuickBarAction.ONE_HANDED -> when (prefs.oneHandedMode) {
        OneHandedMode.OFF -> stringResource(R.string.qb_short_one_hand)
        OneHandedMode.RIGHT -> stringResource(R.string.qb_short_right)
        OneHandedMode.LEFT -> stringResource(R.string.qb_short_left)
    }
    QuickBarAction.INCOGNITO -> stringResource(R.string.qb_short_incognito)
    QuickBarAction.QUICK_SEARCH -> stringResource(R.string.qb_short_search)
    QuickBarAction.APPLE_MODE -> stringResource(R.string.qb_short_glass)
    QuickBarAction.LANGUAGE -> stringResource(R.string.qb_short_language)
    QuickBarAction.UNDO -> stringResource(R.string.btn_undo)
    QuickBarAction.SNIPPETS -> stringResource(R.string.qb_short_snippets)
    QuickBarAction.TRANSLATE -> stringResource(R.string.qb_short_translate)
}

@Composable
fun QuickBarAction.title(): String = when (this) {
    QuickBarAction.WRITING_TOOLS -> stringResource(R.string.qb_title_writing)
    QuickBarAction.CLIPBOARD -> stringResource(R.string.clipboard_title)
    QuickBarAction.TEXT_EDIT -> stringResource(R.string.qb_title_text_edit)
    QuickBarAction.SCAN_TEXT -> stringResource(R.string.scan_text_title)
    QuickBarAction.SETTINGS -> stringResource(R.string.settings_title)
    QuickBarAction.RESIZE -> stringResource(R.string.qb_title_resize)
    QuickBarAction.EMOJI -> stringResource(R.string.qb_title_emoji)
    QuickBarAction.ONE_HANDED -> stringResource(R.string.qb_title_one_handed)
    QuickBarAction.INCOGNITO -> stringResource(R.string.qb_title_incognito)
    QuickBarAction.QUICK_SEARCH -> stringResource(R.string.qb_title_quick_search)
    QuickBarAction.APPLE_MODE -> stringResource(R.string.qb_title_glass_mode)
    QuickBarAction.LANGUAGE -> stringResource(R.string.qb_title_language)
    QuickBarAction.UNDO -> stringResource(R.string.qb_title_undo)
    QuickBarAction.SNIPPETS -> stringResource(R.string.qb_title_snippets)
    QuickBarAction.TRANSLATE -> stringResource(R.string.qb_title_translate)
}

@Composable
fun QuickBarAction.description(): String = when (this) {
    QuickBarAction.WRITING_TOOLS -> stringResource(R.string.qb_desc_writing)
    QuickBarAction.CLIPBOARD -> stringResource(R.string.qb_desc_clipboard)
    QuickBarAction.TEXT_EDIT -> stringResource(R.string.qb_desc_text_edit)
    QuickBarAction.SCAN_TEXT -> stringResource(R.string.qb_desc_scan_text)
    QuickBarAction.SETTINGS -> stringResource(R.string.qb_desc_settings)
    QuickBarAction.RESIZE -> stringResource(R.string.qb_desc_resize)
    QuickBarAction.EMOJI -> stringResource(R.string.qb_desc_emoji)
    QuickBarAction.ONE_HANDED -> stringResource(R.string.qb_desc_one_handed)
    QuickBarAction.INCOGNITO -> stringResource(R.string.qb_desc_incognito)
    QuickBarAction.QUICK_SEARCH -> stringResource(R.string.qb_desc_quick_search)
    QuickBarAction.APPLE_MODE -> stringResource(R.string.qb_desc_glass_mode)
    QuickBarAction.LANGUAGE -> stringResource(R.string.qb_desc_language)
    QuickBarAction.UNDO -> stringResource(R.string.qb_desc_undo)
    QuickBarAction.SNIPPETS -> stringResource(R.string.qb_desc_snippets)
    QuickBarAction.TRANSLATE -> stringResource(R.string.qb_desc_translate)
}

fun QuickBarAction.isHighlighted(prefs: TapwingPrefs): Boolean = when (this) {
    QuickBarAction.ONE_HANDED -> prefs.oneHandedMode != OneHandedMode.OFF
    QuickBarAction.INCOGNITO -> prefs.incognitoMode
    QuickBarAction.APPLE_MODE -> prefs.appleModeEnabled
    else -> false
}
