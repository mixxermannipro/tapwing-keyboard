// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.clipboard.ClipboardCategory
import com.tapwing.keyboard.clipboard.ClipboardClassifier
import com.tapwing.keyboard.clipboard.ClipboardClip
import com.tapwing.keyboard.clipboard.ClipboardPanelFilter
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.SnippetPlaceholderResolver
import com.tapwing.keyboard.dictionary.TextSnippet
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

private val TRAILING_WORD_REGEX = Regex("""\s*\S+\s*$""")

private enum class ClipboardInputMode {
    NONE,
    SEARCH,
    ADD,
    EDIT
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ClipboardPanel(
    prefs: TapwingPrefs,
    clipsFlow: StateFlow<List<ClipboardClip>>,
    clipsAllowed: Boolean,
    panelHeight: Dp = 270.dp,
    onBack: () -> Unit,
    onPasteClip: (ClipboardClip) -> Unit,
    onPasteRawText: ((String, Boolean) -> Unit)? = null,
    onPasteClipOcr: (ClipboardClip) -> Unit = {},
    onTogglePin: (ClipboardClip) -> Unit,
    onDeleteClip: (ClipboardClip) -> Unit,
    onClearUnpinned: () -> Unit,
    onEditClip: (ClipboardClip, String) -> Boolean = { _, _ -> false },
    onAddManualClip: (String, Boolean) -> Boolean = { _, _ -> false },
    onBatchSetPinned: (Set<String>, Boolean) -> Unit = { _, _ -> },
    onBatchDelete: (Set<String>) -> List<ClipboardClip> = { emptyList() },
    onDeleteClipWithUndo: ((ClipboardClip) -> ClipboardClip?)? = null,
    onClearUnpinnedWithUndo: (() -> List<ClipboardClip>)? = null,
    onRestoreClips: (List<ClipboardClip>) -> Unit = {},
    onToggleClipboardEnabled: ((Boolean) -> Unit)? = null,
    onSwitchLanguage: () -> Unit = {}
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val isGerman = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
    // Collected only inside the panel (previously at the composition root),
    // so clip changes never invalidate the rest of the keyboard. The privacy
    // gate is applied here exactly as before: disallowed -> empty list.
    val collectedClips by clipsFlow.collectAsState()
    val clips: List<ClipboardClip> = if (clipsAllowed) collectedClips else emptyList()

    var filterMode by remember { mutableStateOf(ClipboardPanelFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var inputMode by remember { mutableStateOf(ClipboardInputMode.NONE) }
    var editingClip by remember { mutableStateOf<ClipboardClip?>(null) }
    var editorField by remember { mutableStateOf(TextFieldValue("")) }
    var addAsPinned by remember { mutableStateOf(true) }
    var editorSensitiveRejected by remember { mutableStateOf(false) }
    var stayOpenMultiPaste by remember { mutableStateOf(false) }

    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var undoBuffer by remember { mutableStateOf<List<ClipboardClip>>(emptyList()) }

    val thumbnailCache = remember {
        val maxKb = 8 * 1024
        object : LruCache<String, Bitmap>(maxKb) {
            override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
        }
    }

    // Keep selection clean when clip list changes
    LaunchedEffect(clips) {
        val validIds = clips.map { it.id }.toSet()
        if (selectedIds.any { it !in validIds }) {
            selectedIds = selectedIds.intersect(validIds)
            if (selectedIds.isEmpty() && selectionMode && clips.isEmpty()) {
                selectionMode = false
            }
        }
    }

    // Auto-expire Undo banner after 6 seconds
    LaunchedEffect(undoBuffer) {
        if (undoBuffer.isNotEmpty()) {
            delay(6_000L)
            undoBuffer = emptyList()
        }
    }

    val unpinnedCount = remember(clips) { clips.count { !it.pinned } }
    val pinnedCount = remember(clips) { clips.count { it.pinned } }
    val hasPinned = pinnedCount > 0
    val hasImages = remember(clips) { clips.any { it.isImage } }
    val hasLinks = remember(clips) { clips.any { ClipboardClassifier.matchesFilter(it, ClipboardPanelFilter.LINKS) } }
    val hasContacts = remember(clips) { clips.any { ClipboardClassifier.matchesFilter(it, ClipboardPanelFilter.CONTACTS_ADDRESS) } }
    val hasCodes = remember(clips) { clips.any { ClipboardClassifier.matchesFilter(it, ClipboardPanelFilter.CODES) } }

    // Reset filter to ALL if current smart filter became empty (except when actively searching)
    LaunchedEffect(hasPinned, hasImages, hasLinks, hasContacts, hasCodes) {
        val keep = when (filterMode) {
            ClipboardPanelFilter.ALL, ClipboardPanelFilter.TEXT -> true
            ClipboardPanelFilter.PINNED -> hasPinned
            ClipboardPanelFilter.IMAGES -> hasImages
            ClipboardPanelFilter.LINKS -> hasLinks
            ClipboardPanelFilter.CONTACTS_ADDRESS -> hasContacts
            ClipboardPanelFilter.CODES -> hasCodes
        }
        if (!keep) filterMode = ClipboardPanelFilter.ALL
    }

    val filteredClips = remember(clips, filterMode, searchQuery) {
        ClipboardClassifier.filterAndSearch(clips, filterMode, searchQuery)
    }

    fun startSearch() {
        selectionMode = false
        selectedIds = emptySet()
        editingClip = null
        editorSensitiveRejected = false
        editorField = TextFieldValue(searchQuery, TextRange(searchQuery.length))
        inputMode = ClipboardInputMode.SEARCH
    }

    fun startAddClip() {
        selectionMode = false
        selectedIds = emptySet()
        editingClip = null
        addAsPinned = true
        editorSensitiveRejected = false
        editorField = TextFieldValue("")
        inputMode = ClipboardInputMode.ADD
    }

    fun startEditClip(clip: ClipboardClip) {
        if (clip.isImage) return
        selectionMode = false
        selectedIds = emptySet()
        editingClip = clip
        editorSensitiveRejected = false
        editorField = TextFieldValue(clip.text, TextRange(clip.text.length))
        inputMode = ClipboardInputMode.EDIT
    }

    fun closeInlineInput() {
        inputMode = ClipboardInputMode.NONE
        editingClip = null
        editorSensitiveRejected = false
    }

    fun submitInlineEditor() {
        val text = editorField.text
        when (inputMode) {
            ClipboardInputMode.SEARCH -> {
                searchQuery = text
                closeInlineInput()
            }
            ClipboardInputMode.ADD -> {
                if (text.isBlank()) return
                val ok = onAddManualClip(text, addAsPinned)
                if (ok) {
                    closeInlineInput()
                } else {
                    editorSensitiveRejected = true
                }
            }
            ClipboardInputMode.EDIT -> {
                val target = editingClip ?: return
                if (text.isBlank()) return
                val ok = onEditClip(target, text)
                if (ok) {
                    closeInlineInput()
                } else {
                    editorSensitiveRejected = true
                }
            }
            ClipboardInputMode.NONE -> Unit
        }
    }

    val inlineTypingActive = inputMode != ClipboardInputMode.NONE

    if (inlineTypingActive) {
        ClipboardInlineInputView(
            prefs = prefs,
            mode = inputMode,
            field = editorField,
            addAsPinned = addAsPinned,
            sensitiveRejected = editorSensitiveRejected,
            matchingClips = if (inputMode == ClipboardInputMode.SEARCH) filteredClips else emptyList(),
            onFieldChange = { next ->
                editorField = next
                editorSensitiveRejected = false
                if (inputMode == ClipboardInputMode.SEARCH) {
                    searchQuery = next.text
                }
            },
            onToggleAddAsPinned = { addAsPinned = !addAsPinned },
            onPasteFromSearch = { clip ->
                closeInlineInput()
                onPasteClip(clip)
            },
            onSubmit = ::submitInlineEditor,
            onCancel = ::closeInlineInput,
            onSwitchLanguage = onSwitchLanguage
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(panelHeight)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        // Header Row
        if (selectionMode) {
            val allVisibleSelected = filteredClips.isNotEmpty() && filteredClips.all { it.id in selectedIds }
            val selectedClips = clips.filter { it.id in selectedIds }
            val allSelectedPinned = selectedClips.isNotEmpty() && selectedClips.all { it.pinned }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = {
                        selectionMode = false
                        selectedIds = emptySet()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.btn_cancel), tint = kbColors.keyText)
                }
                Text(
                    text = stringResource(R.string.clipboard_selected_count, selectedIds.size),
                    color = kbColors.keyText,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        selectedIds = if (allVisibleSelected) emptySet() else filteredClips.map { it.id }.toSet()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Rounded.SelectAll,
                        contentDescription = stringResource(R.string.clipboard_select_all),
                        tint = if (allVisibleSelected) kbColors.actionSurface else kbColors.keyText,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    enabled = selectedIds.isNotEmpty(),
                    onClick = {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onBatchSetPinned(selectedIds, !allSelectedPinned)
                        selectionMode = false
                        selectedIds = emptySet()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Rounded.PushPin,
                        contentDescription = stringResource(
                            if (allSelectedPinned) R.string.cd_unpin else R.string.cd_pin
                        ),
                        tint = if (selectedIds.isNotEmpty()) kbColors.actionSurface else kbColors.keyHintText,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    enabled = selectedIds.isNotEmpty(),
                    onClick = {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        val removed = onBatchDelete(selectedIds)
                        if (removed.isNotEmpty()) {
                            undoBuffer = removed
                        }
                        selectionMode = false
                        selectedIds = emptySet()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_delete),
                        tint = if (selectedIds.isNotEmpty()) kbColors.keyText else kbColors.keyHintText,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = kbColors.keyText
                        )
                    }
                    val titleText = if (pinnedCount > 0) {
                        "${stringResource(R.string.clipboard_title)} ($unpinnedCount/${prefs.clipboardMaxItems} · ★$pinnedCount)"
                    } else {
                        "${stringResource(R.string.clipboard_title)} ($unpinnedCount/${prefs.clipboardMaxItems})"
                    }
                    Text(
                        text = titleText,
                        color = kbColors.keyText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            startSearch()
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.clipboard_search_hint),
                            tint = if (searchQuery.isNotBlank()) kbColors.accentForeground else kbColors.keyText,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            startAddClip()
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.clipboard_add_clip),
                            tint = kbColors.keyText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (onToggleClipboardEnabled != null) {
                        val toggleCd = stringResource(R.string.clipboard_toggle_cd)
                        Switch(
                            checked = prefs.clipboardEnabled,
                            onCheckedChange = { enabled ->
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onToggleClipboardEnabled(enabled)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = kbColors.actionText,
                                checkedTrackColor = kbColors.actionSurface,
                                uncheckedThumbColor = kbColors.keyHintText,
                                uncheckedTrackColor = kbColors.cardSurface,
                                uncheckedBorderColor = kbColors.keyBorder
                            ),
                            modifier = Modifier
                                .scale(0.76f)
                                .semantics { contentDescription = toggleCd }
                        )
                    }
                }
                if (clips.isNotEmpty() || unpinnedCount > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (clips.isNotEmpty() && onPasteRawText != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (stayOpenMultiPaste) kbColors.actionSurface.copy(alpha = 0.24f) else kbColors.cardSurface,
                                border = if (stayOpenMultiPaste) BorderStroke(1.dp, kbColors.accentForeground) else null,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clickable(role = Role.Switch) {
                                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        stayOpenMultiPaste = !stayOpenMultiPaste
                                    }
                            ) {
                                Text(
                                    text = stringResource(R.string.clipboard_multi_paste),
                                    color = if (stayOpenMultiPaste) kbColors.accentForeground else kbColors.keyHintText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (stayOpenMultiPaste) FontWeight.SemiBold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        if (clips.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    selectionMode = true
                                    selectedIds = emptySet()
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Checklist,
                                    contentDescription = stringResource(R.string.clipboard_multi_select),
                                    tint = kbColors.keyText,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (unpinnedCount > 0) {
                            TextButton(
                                onClick = {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    val removed = onClearUnpinnedWithUndo?.invoke() ?: run {
                                        onClearUnpinned()
                                        emptyList()
                                    }
                                    if (removed.isNotEmpty()) {
                                        undoBuffer = removed
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.clipboard_clear),
                                    color = kbColors.accentForeground,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }

        // Active search filter pill (when search query applied after collapsing keyboard)
        if (searchQuery.isNotBlank() && !selectionMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = kbColors.actionSurface.copy(alpha = 0.22f),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { startSearch() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = kbColors.keyText, modifier = Modifier.size(14.dp))
                        Text(
                            text = searchQuery,
                            color = kbColors.keyText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.search_clear),
                            tint = kbColors.keyHintText,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable { searchQuery = "" }
                        )
                    }
                }
            }
        }

        // Undo Banner (for deleted or cleared text clips)
        if (undoBuffer.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = kbColors.cardAltSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.clipboard_deleted_notice, undoBuffer.size),
                        color = kbColors.keyText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onRestoreClips(undoBuffer)
                            undoBuffer = emptyList()
                        }
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Undo,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.btn_undo), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Smart Category Filter Bar
        if (clips.isNotEmpty() && !selectionMode) {
            val filterAll = stringResource(R.string.clipboard_filter_all)
            val filterPinned = stringResource(R.string.clipboard_filter_pinned)
            val filterLinks = stringResource(R.string.clipboard_filter_links)
            val filterContacts = stringResource(R.string.clipboard_filter_contacts)
            val filterCodes = stringResource(R.string.clipboard_filter_codes)
            val filterImages = stringResource(R.string.clipboard_filter_images)
            val filterText = stringResource(R.string.clipboard_filter_text)
            val tabs = buildList {
                add(ClipboardPanelFilter.ALL to filterAll)
                if (hasPinned) add(ClipboardPanelFilter.PINNED to filterPinned)
                if (hasLinks) add(ClipboardPanelFilter.LINKS to filterLinks)
                if (hasContacts) add(ClipboardPanelFilter.CONTACTS_ADDRESS to filterContacts)
                if (hasCodes) add(ClipboardPanelFilter.CODES to filterCodes)
                if (hasImages) add(ClipboardPanelFilter.IMAGES to filterImages)
                if (hasImages || hasLinks || hasContacts || hasCodes) add(ClipboardPanelFilter.TEXT to filterText)
            }
            if (tabs.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    tabs.forEach { (filter, label) ->
                        val selected = filterMode == filter
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) kbColors.actionSurface.copy(alpha = 0.28f) else kbColors.cardSurface,
                            border = if (selected) BorderStroke(1.dp, kbColors.actionSurface) else null,
                            modifier = Modifier.clickable {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                filterMode = filter
                            }
                        ) {
                            Text(
                                text = label,
                                color = kbColors.keyText,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        if (filteredClips.isEmpty()) {
            if (searchQuery.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.clipboard_no_search_results),
                        color = kbColors.keyHintText,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            } else if (!prefs.clipboardEnabled) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.clipboard_disabled_notice),
                        color = kbColors.keyHintText,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                val tips = listOf(
                    Icons.Rounded.ContentCopy to stringResource(R.string.clipboard_tip_copy),
                    Icons.Rounded.PushPin to stringResource(R.string.clipboard_tip_pin),
                    Icons.Rounded.Lock to stringResource(R.string.clipboard_tip_privacy)
                )
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(top = 4.dp)
                ) {
                    items(tips) { (icon, text) ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = kbColors.cardSurface
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = kbColors.actionSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = text,
                                    color = kbColors.keyText,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    }
                }
            }
        } else {
            val nowMs = remember(clips) { System.currentTimeMillis() }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                items(filteredClips, key = { it.id }) { clip ->
                    val isSelected = clip.id in selectedIds
                    val category = remember(clip.id, clip.text, clip.isImage) {
                        ClipboardClassifier.classify(clip.text, clip.isImage)
                    }
                    val ageText = remember(clip.timestampMs, nowMs, isGerman) {
                        ClipboardClassifier.formatCompactAge(clip.timestampMs, nowMs, isGerman)
                    }
                    val thumb by produceState<Bitmap?>(
                        initialValue = clip.imagePath?.let { thumbnailCache.get(it) },
                        clip.imagePath
                    ) {
                        val path = clip.imagePath
                        if (path == null) {
                            value = null
                            return@produceState
                        }
                        val cached = thumbnailCache.get(path)
                        if (cached != null) {
                            value = cached
                            return@produceState
                        }
                        value = withContext(Dispatchers.IO) {
                            runCatching {
                                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                                BitmapFactory.decodeFile(path, opts)?.also { bmp ->
                                    thumbnailCache.put(path, bmp)
                                }
                            }.getOrNull()
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = when {
                            isSelected -> kbColors.actionSurface.copy(alpha = 0.24f)
                            clip.pinned -> kbColors.cardAltSurface
                            else -> kbColors.cardSurface
                        },
                        border = if (isSelected) BorderStroke(1.5.dp, kbColors.actionSurface) else null,
                        modifier = Modifier.combinedClickable(
                            onClick = {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                if (selectionMode) {
                                    selectedIds = if (isSelected) selectedIds - clip.id else selectedIds + clip.id
                                } else if (!clip.isImage && stayOpenMultiPaste && onPasteRawText != null) {
                                    onPasteRawText(clip.text, false)
                                } else {
                                    onPasteClip(clip)
                                }
                            },
                            onLongClick = {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                selectionMode = true
                                selectedIds = selectedIds + clip.id
                            }
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            // Top meta line (category badge + age or selection checkbox)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    categoryBadgeIcon(category)?.let { icon ->
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = null,
                                            tint = kbColors.actionSurface,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                    if (ageText.isNotEmpty()) {
                                        Text(
                                            text = ageText,
                                            color = kbColors.keyHintText,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                if (selectionMode) {
                                    Icon(
                                        imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (isSelected) kbColors.actionSurface else kbColors.keyHintText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                            ) {
                                val bmp = thumb
                                if (clip.isImage && bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = clip.text,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(64.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                } else {
                                    Text(
                                        text = clip.text.trimStart('\r', '\n').ifEmpty { clip.text },
                                        color = kbColors.keyText,
                                        fontSize = 13.sp,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(end = 4.dp)
                                    )
                                }
                            }

                            if (!selectionMode && !clip.isImage && onPasteRawText != null) {
                                val entities = remember(clip.id, clip.text) {
                                    ClipboardClassifier.extractEntities(clip.text, maxEntities = 2)
                                }
                                if (entities.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        entities.forEach { entity ->
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = kbColors.actionSurface.copy(alpha = 0.16f),
                                                modifier = Modifier.clickable {
                                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                    onPasteRawText(entity.value, !stayOpenMultiPaste)
                                                }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    categoryBadgeIcon(entity.category)?.let { icon ->
                                                        Icon(
                                                            imageVector = icon,
                                                            contentDescription = null,
                                                            tint = kbColors.actionSurface,
                                                            modifier = Modifier.size(11.dp)
                                                        )
                                                    }
                                                    Text(
                                                        text = entity.value.take(22),
                                                        color = kbColors.keyText,
                                                        fontSize = 10.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (!selectionMode) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (clip.isImage) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = kbColors.actionSurface.copy(alpha = 0.18f),
                                            modifier = Modifier
                                                .weight(1f, fill = false)
                                                .clickable {
                                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                    onPasteClipOcr(clip)
                                                }
                                        ) {
                                            Text(
                                                text = stringResource(R.string.strip_screenshot_ocr),
                                                color = kbColors.keyText,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                                            )
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier.weight(1f, fill = false),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .clip(CircleShape)
                                                    .clickable(role = Role.Button) {
                                                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                        startEditClip(clip)
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Edit,
                                                    contentDescription = stringResource(R.string.clipboard_edit_clip),
                                                    tint = kbColors.keyHintText,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            if (onPasteRawText != null && clip.text.contains('\n')) {
                                                Surface(
                                                    shape = RoundedCornerShape(7.dp),
                                                    color = kbColors.cardAltSurface,
                                                    modifier = Modifier
                                                        .weight(1f, fill = false)
                                                        .clickable {
                                                            if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                            onPasteRawText(
                                                                ClipboardClassifier.normalizePlainText(clip.text),
                                                                !stayOpenMultiPaste
                                                            )
                                                        }
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.clipboard_paste_plain),
                                                        color = kbColors.keyHintText,
                                                        fontSize = 9.5.sp,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .clickable(role = Role.Button) {
                                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                    onTogglePin(clip)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.PushPin,
                                                contentDescription = stringResource(
                                                    if (clip.pinned) R.string.cd_unpin else R.string.cd_pin
                                                ),
                                                tint = if (clip.pinned) kbColors.accentForeground else kbColors.keyHintText,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .clickable(role = Role.Button) {
                                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                    val removed = onDeleteClipWithUndo?.invoke(clip) ?: run {
                                                        onDeleteClip(clip)
                                                        null
                                                    }
                                                    if (removed != null) {
                                                        undoBuffer = listOf(removed)
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = stringResource(R.string.cd_delete),
                                                tint = kbColors.keyHintText,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipboardInlineInputView(
    prefs: TapwingPrefs,
    mode: ClipboardInputMode,
    field: TextFieldValue,
    addAsPinned: Boolean,
    sensitiveRejected: Boolean,
    matchingClips: List<ClipboardClip>,
    onFieldChange: (TextFieldValue) -> Unit,
    onToggleAddAsPinned: () -> Unit,
    onPasteFromSearch: (ClipboardClip) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    onSwitchLanguage: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    var page by remember { mutableStateOf(KeyboardLayoutPage.LETTERS) }
    var shift by remember { mutableStateOf(ShiftState.OFF) }
    val lastShiftTapMsHolder = remember { longArrayOf(0L) }
    val maxLen = if (mode == ClipboardInputMode.SEARCH) 160 else com.tapwing.keyboard.clipboard.ClipboardStore.MAX_CLIP_CHARS

    fun replaceSelection(text: String, start: Int = field.selection.min) {
        val safeStart = start.coerceIn(0, field.text.length)
        val safeEnd = field.selection.max.coerceIn(safeStart, field.text.length)
        val result = field.text.replaceRange(safeStart, safeEnd, text)
        // Always allow shrinking edits (e.g. Backspace) even if an imported clip exceeded maxLen
        if (result.length <= maxLen || result.length < field.text.length) {
            onFieldChange(TextFieldValue(result, TextRange(safeStart + text.length)))
        }
    }

    fun backspace() {
        val cursor = field.selection.min.coerceIn(0, field.text.length)
        val from = if (field.selection.collapsed && cursor > 0) {
            val len = com.tapwing.keyboard.ime.lastGraphemeClusterLength(field.text.substring(0, cursor)).coerceAtLeast(1)
            (cursor - len).coerceAtLeast(0)
        } else {
            cursor
        }
        replaceSelection("", from)
    }

    Column(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onCancel, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = kbColors.keyText
                    )
                }
                OutlinedTextField(
                    value = field,
                    onValueChange = { if (it.text.length <= maxLen) onFieldChange(it) },
                    modifier = Modifier.weight(1f),
                    singleLine = mode == ClipboardInputMode.SEARCH,
                    maxLines = if (mode == ClipboardInputMode.SEARCH) 1 else 3,
                    keyboardOptions = KeyboardOptions(showKeyboardOnFocus = false),
                    label = {
                        Text(
                            when (mode) {
                                ClipboardInputMode.SEARCH -> stringResource(R.string.clipboard_search_hint)
                                ClipboardInputMode.ADD -> stringResource(R.string.clipboard_add_clip)
                                ClipboardInputMode.EDIT -> stringResource(R.string.clipboard_edit_clip)
                                ClipboardInputMode.NONE -> ""
                            }
                        )
                    },
                    trailingIcon = if (field.text.isNotEmpty()) {
                        {
                            IconButton(onClick = { onFieldChange(TextFieldValue("")) }) {
                                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.search_clear))
                            }
                        }
                    } else null
                )
            }

            if (sensitiveRejected) {
                Text(
                    text = stringResource(R.string.clipboard_sensitive_not_saved),
                    color = androidx.compose.material3.MaterialTheme.colorScheme.error,
                    fontSize = 11.5.sp
                )
            }

            if (mode == ClipboardInputMode.SEARCH && matchingClips.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    matchingClips.take(6).forEach { clip ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = kbColors.cardSurface,
                            modifier = Modifier.clickable { onPasteFromSearch(clip) }
                        ) {
                            Text(
                                text = clip.text.replace('\n', ' ').take(34),
                                color = kbColors.keyText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (mode == ClipboardInputMode.ADD) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (addAsPinned) kbColors.actionSurface.copy(alpha = 0.25f) else kbColors.cardSurface,
                        modifier = Modifier.clickable { onToggleAddAsPinned() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.PushPin,
                                contentDescription = null,
                                tint = if (addAsPinned) kbColors.actionSurface else kbColors.keyHintText,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = stringResource(R.string.clipboard_filter_pinned),
                                color = kbColors.keyText,
                                fontSize = 12.sp
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.width(1.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onCancel) {
                        Text(stringResource(R.string.btn_cancel), fontSize = 12.sp)
                    }
                    Button(
                        onClick = onSubmit,
                        enabled = mode == ClipboardInputMode.SEARCH || field.text.isNotBlank()
                    ) {
                        Text(
                            text = stringResource(
                                if (mode == ClipboardInputMode.SEARCH) R.string.btn_done else R.string.btn_save
                            ),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        val inlineGridPrefs = remember(prefs) {
            prefs.copy(showNumberRow = false, oneHandedMode = OneHandedMode.OFF, glideTypingEnabled = false)
        }
        KeyboardGrid(
            prefs = inlineGridPrefs,
            layoutPage = page,
            shiftState = shift,
            imeActionLabel = if (mode == ClipboardInputMode.SEARCH) KeyActionLabel.SEARCH else KeyActionLabel.DONE,
            onKeyPress = { key, output ->
                when (key.type) {
                    KeyActionType.SHIFT -> {
                        val res = resolveShiftTap(
                            currentState = shift,
                            activatedByAutoCap = false,
                            lastManualTapUptimeMs = lastShiftTapMsHolder[0],
                            nowUptimeMs = android.os.SystemClock.uptimeMillis()
                        )
                        shift = res.nextState
                        lastShiftTapMsHolder[0] = res.lastManualTapUptimeMs
                    }
                    KeyActionType.BACKSPACE -> backspace()
                    KeyActionType.SYMBOLS_TOGGLE -> page = if (page == KeyboardLayoutPage.LETTERS) {
                        KeyboardLayoutPage.SYMBOLS
                    } else KeyboardLayoutPage.LETTERS
                    KeyActionType.SYMBOLS_EXT_TOGGLE -> page = if (page == KeyboardLayoutPage.SYMBOLS_EXT) {
                        KeyboardLayoutPage.SYMBOLS
                    } else KeyboardLayoutPage.SYMBOLS_EXT
                    KeyActionType.NUMPAD_TOGGLE -> page = if (page == KeyboardLayoutPage.NUMPAD) {
                        KeyboardLayoutPage.SYMBOLS
                    } else KeyboardLayoutPage.NUMPAD
                    KeyActionType.LANGUAGE_SWITCH -> onSwitchLanguage()
                    KeyActionType.ENTER -> {
                        if (mode == ClipboardInputMode.SEARCH) {
                            onSubmit()
                        } else {
                            replaceSelection("\n")
                        }
                    }
                    KeyActionType.SPACE -> replaceSelection(" ")
                    KeyActionType.EMOJI_PANEL -> Unit
                    KeyActionType.CHAR, KeyActionType.COMMA, KeyActionType.PERIOD -> {
                        replaceSelection(output)
                        if (shift == ShiftState.ONCE) shift = ShiftState.OFF
                    }
                }
            },
            onSwipeWord = { _, _ -> },
            onCursorMove = { dx, _ ->
                if (dx != 0 && field.text.isNotEmpty()) {
                    val cur = field.selection.end.coerceIn(0, field.text.length)
                    val target = runCatching {
                        Character.offsetByCodePoints(field.text, cur, dx)
                    }.getOrElse {
                        if (dx > 0) field.text.length else 0
                    }.coerceIn(0, field.text.length)
                    onFieldChange(field.copy(selection = TextRange(target)))
                }
            },
            onDeletePreviousWord = {
                val start = TRAILING_WORD_REGEX.find(field.text.take(field.selection.min))?.range?.first
                if (start == null) backspace() else replaceSelection("", start)
            },
            onSwitchLanguage = onSwitchLanguage,
            onToggleOneHandedSide = {},
            onExitOneHanded = {}
        )
    }
}

private fun categoryBadgeIcon(category: ClipboardCategory) = when (category) {
    ClipboardCategory.URL -> Icons.Rounded.Link
    ClipboardCategory.EMAIL -> Icons.Rounded.Email
    ClipboardCategory.PHONE -> Icons.Rounded.Phone
    ClipboardCategory.ADDRESS -> Icons.Rounded.LocationOn
    ClipboardCategory.CODE -> Icons.Rounded.Key
    ClipboardCategory.IMAGE, ClipboardCategory.TEXT -> null
}

@Composable
fun SnippetsPanel(
    prefs: TapwingPrefs,
    snippets: List<TextSnippet>,
    latestClipboardText: String,
    onBack: () -> Unit,
    onInsertSnippet: (TextSnippet, String) -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.cd_back), tint = kbColors.keyText)
            }
            Text(
                text = stringResource(R.string.snippets_panel_title, snippets.size),
                color = kbColors.keyText,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                modifier = Modifier.weight(1f)
            )
        }

        if (snippets.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.snippets_panel_empty),
                    color = kbColors.keyHintText,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                items(snippets, key = { it.id }) { snippet ->
                    val resolved = remember(snippet, prefs.activeLocale, latestClipboardText, prefs.snippetUserName, prefs.snippetUserEmail, prefs.personalProfile) {
                        SnippetPlaceholderResolver.resolve(
                            template = snippet.body,
                            locale = prefs.activeLocale,
                            latestClipboardText = latestClipboardText,
                            userName = prefs.snippetUserName,
                            userEmail = prefs.snippetUserEmail,
                            profile = prefs.personalProfile
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = kbColors.cardSurface,
                        modifier = Modifier.clickable { onInsertSnippet(snippet, resolved) }
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = kbColors.actionSurface.copy(alpha = 0.22f)
                                ) {
                                    Text(
                                        text = snippet.trigger,
                                        color = kbColors.keyText,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = snippet.title,
                                    color = kbColors.keyText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = resolved,
                                color = kbColors.keyHintText,
                                fontSize = 11.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
