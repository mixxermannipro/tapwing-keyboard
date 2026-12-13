// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.OfflineDictionaryPackManager
import com.tapwing.keyboard.dictionary.PackInstallState
import com.tapwing.keyboard.ui.keyboard.title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun DictionaryLearningScreen(
    prefs: TapwingPrefs,
    dictionaryStore: AdaptiveDictionaryStore,
    packManager: OfflineDictionaryPackManager,
    externalRevision: Int = 0,
    onDictionaryChanged: () -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val packStates by packManager.states.collectAsState()
    var revision by remember { mutableIntStateOf(0) }
    val effectiveRevision = revision + externalRevision
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var showAllCustomWords by remember { mutableStateOf(false) }
    var showAllShortcuts by remember { mutableStateOf(false) }
    var showAllLearned by remember { mutableStateOf(false) }
    var newWordInput by remember { mutableStateOf("") }
    var newShortcutTrigger by remember { mutableStateOf("") }
    var newShortcutExpansion by remember { mutableStateOf("") }
    var newSnippetTrigger by remember { mutableStateOf("") }
    var newSnippetTitle by remember { mutableStateOf("") }
    var newSnippetBody by remember { mutableStateOf("") }

    val stats = remember(effectiveRevision) { dictionaryStore.stats() }
    val allCustomWords = remember(effectiveRevision) { dictionaryStore.listCustomWords() }
    val allLearnedWords = remember(effectiveRevision) { dictionaryStore.listTopLearnedWords(200) }
    val allVoiceCorrections = remember(effectiveRevision) { dictionaryStore.listVoiceCorrections() }
    val allRejectedWords = remember(effectiveRevision) { dictionaryStore.listRejectedCorrections() }
    val allShortcuts = remember(effectiveRevision) { dictionaryStore.listShortcuts() }
    val snippets = remember(effectiveRevision) { dictionaryStore.listSnippets() }

    val query = searchQuery.trim()
    val filteredCustomWords = remember(allCustomWords, query) {
        if (query.isEmpty()) allCustomWords
        else allCustomWords.filter { it.first.contains(query, ignoreCase = true) }
    }
    val customWords = remember(filteredCustomWords, showAllCustomWords, query) {
        if (showAllCustomWords || query.isNotEmpty()) filteredCustomWords else filteredCustomWords.take(25)
    }
    val filteredShortcuts = remember(allShortcuts, query) {
        if (query.isEmpty()) allShortcuts
        else allShortcuts.filter {
            it.first.contains(query, ignoreCase = true) || it.second.contains(query, ignoreCase = true)
        }
    }
    val shortcuts = remember(filteredShortcuts, showAllShortcuts, query) {
        if (showAllShortcuts || query.isNotEmpty()) filteredShortcuts else filteredShortcuts.take(20)
    }
    val filteredLearnedWords = remember(allLearnedWords, query) {
        if (query.isEmpty()) allLearnedWords
        else allLearnedWords.filter { it.first.contains(query, ignoreCase = true) }
    }
    val learnedWords = remember(filteredLearnedWords, showAllLearned, query) {
        if (showAllLearned || query.isNotEmpty()) filteredLearnedWords else filteredLearnedWords.take(12)
    }
    val voiceCorrections = remember(allVoiceCorrections, query) {
        val base = if (query.isEmpty()) allVoiceCorrections else allVoiceCorrections.filter {
            it.first.contains(query, ignoreCase = true) || it.second.contains(query, ignoreCase = true)
        }
        if (query.isNotEmpty()) base else base.take(20)
    }
    val rejectedWords = remember(allRejectedWords, query) {
        val base = if (query.isEmpty()) allRejectedWords else allRejectedWords.filter {
            it.contains(query, ignoreCase = true)
        }
        if (query.isNotEmpty()) base else base.take(12)
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            dictionaryStore.importStream(stream)
                        } ?: throw IllegalStateException(resources.getString(R.string.dict_err_read_file))
                    }
                }.onSuccess { result ->
                    revision++
                    onDictionaryChanged()
                    statusMessage = when (result.sourceFormat) {
                        "gboard_zip" -> resources.getString(R.string.dict_import_zip_fmt, result.addedWords, result.addedShortcuts)
                        "gboard_tsv" -> resources.getString(R.string.dict_import_tsv_fmt, result.addedWords, result.addedShortcuts)
                        else -> resources.getString(R.string.dict_import_default_fmt, result.addedWords, result.addedShortcuts)
                    }
                }.onFailure { err ->
                    statusMessage = err.localizedMessage ?: "Import error"
                }
            }
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val localeTag = when {
                            prefs.activeLocale.startsWith("de") -> "de-DE"
                            prefs.activeLocale.startsWith("en") -> "en-US"
                            else -> prefs.activeLocale
                        }
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            dictionaryStore.exportGboardZip(out, defaultLocaleTag = localeTag)
                        } ?: 0
                    }
                }.onSuccess { count ->
                    statusMessage = resources.getString(R.string.dict_export_zip_fmt, count)
                }.onFailure { err ->
                    statusMessage = err.localizedMessage ?: "Export error"
                }
            }
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                            it.write(dictionaryStore.exportJson())
                        }
                    }
                }.onSuccess {
                    statusMessage = resources.getString(R.string.dict_export_json_ok)
                }.onFailure { err ->
                    statusMessage = err.localizedMessage ?: "Export error"
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.dict_learning_header))
                AppleGroupedSurface {
                    MinimalToggleRow(
                        title = stringResource(R.string.privacy_learning_toggle),
                        checked = prefs.learningEnabled
                    ) { v -> onUpdatePrefs { it.copy(learningEnabled = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = stringResource(R.string.corr_learn_per_app),
                        checked = prefs.perAppLearningEnabled,
                        enabled = prefs.learningEnabled
                    ) { v -> onUpdatePrefs { it.copy(perAppLearningEnabled = v) } }
                }
                AppleSectionFooter(stringResource(R.string.dict_learning_footer))
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.dict_stats_header))
                AppleGroupedSurface {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StatBadge(stringResource(R.string.dict_stat_words), stats.customWordCount.toString())
                        StatBadge(stringResource(R.string.dict_stat_shortcuts), stats.shortcutCount.toString())
                        StatBadge(stringResource(R.string.dict_stat_learned), stats.learnedWordCount.toString())
                        StatBadge(stringResource(R.string.dict_stat_bigrams), stats.learnedBigramCount.toString())
                        StatBadge(stringResource(R.string.dict_stat_trigrams), stats.learnedTrigramCount.toString())
                    }
                }
                AppleSectionFooter(stringResource(R.string.dict_stats_footer))
            }
        }

        item {
            Column {
                AppleSectionHeader("Import & Export")
                AppleGroupedSurface {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                importLauncher.launch(
                                    arrayOf(
                                        "application/zip",
                                        "application/x-zip-compressed",
                                        "application/octet-stream",
                                        "text/*",
                                        "application/json",
                                        "*/*"
                                    )
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(stringResource(R.string.dict_import_btn), fontSize = 13.sp)
                        }
                        FilledTonalButton(
                            onClick = { exportZipLauncher.launch("Tapwing-PersonalDictionary.zip") },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Export (.zip)", fontSize = 13.sp)
                        }
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.dict_export_json_btn),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        exportJsonLauncher.launch("tapwing-dictionary.json")
                    }
                    if (statusMessage != null) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        Text(
                            text = statusMessage!!,
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }
                }
                AppleSectionFooter(stringResource(R.string.dict_import_export_footer))
            }
        }

        item {
            AppleGroupedSurface {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppleInlineField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = stringResource(R.string.dict_search_hint),
                        modifier = Modifier.weight(1f)
                    )
                    if (searchQuery.isNotEmpty()) {
                        TextButton(onClick = { searchQuery = "" }) {
                            Text(stringResource(R.string.search_clear), fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.dict_custom_words_header))
                AppleGroupedSurface {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppleInlineField(
                            value = newWordInput,
                            onValueChange = { newWordInput = it },
                            placeholder = stringResource(R.string.dict_add_word_hint),
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = {
                                dictionaryStore.addCustomWord(newWordInput)
                                newWordInput = ""
                                revision++
                                onDictionaryChanged()
                            },
                            enabled = newWordInput.trim().length >= 2,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(42.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.dict_cd_add_word),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    customWords.forEach { (word, weight) ->
                        AppleHairlineDivider(startIndent = 16.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("$word ($weight)", modifier = Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(
                                onClick = {
                                    dictionaryStore.removeCustomWord(word)
                                    revision++
                                    onDictionaryChanged()
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.dict_cd_delete_word, word),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    if (query.isEmpty() && filteredCustomWords.size > 25) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalActionRow(
                            title = if (showAllCustomWords) {
                                stringResource(R.string.dict_show_less)
                            } else {
                                stringResource(R.string.dict_show_all, filteredCustomWords.size)
                            },
                            textColor = MaterialTheme.colorScheme.primary
                        ) {
                            showAllCustomWords = !showAllCustomWords
                        }
                    }
                }
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.dict_shortcuts_header))
                AppleGroupedSurface {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppleInlineField(
                                value = newShortcutTrigger,
                                onValueChange = { newShortcutTrigger = it },
                                placeholder = stringResource(R.string.dict_shortcut_trigger_hint),
                                modifier = Modifier.weight(0.38f)
                            )
                            AppleInlineField(
                                value = newShortcutExpansion,
                                onValueChange = { newShortcutExpansion = it },
                                placeholder = stringResource(R.string.dict_shortcut_phrase_hint),
                                modifier = Modifier.weight(0.62f)
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                dictionaryStore.addShortcut(newShortcutTrigger, newShortcutExpansion)
                                newShortcutTrigger = ""
                                newShortcutExpansion = ""
                                revision++
                                onDictionaryChanged()
                            },
                            enabled = newShortcutTrigger.isNotBlank() && newShortcutExpansion.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.dict_save_shortcut), fontSize = 13.sp)
                        }
                    }
                    shortcuts.forEach { (trigger, expansion) ->
                        AppleHairlineDivider(startIndent = 16.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "$trigger → $expansion",
                                modifier = Modifier.weight(1f),
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = {
                                    dictionaryStore.removeShortcut(trigger)
                                    revision++
                                    onDictionaryChanged()
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.dict_cd_delete_shortcut, trigger),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    if (query.isEmpty() && filteredShortcuts.size > 20) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalActionRow(
                            title = if (showAllShortcuts) {
                                stringResource(R.string.dict_show_less)
                            } else {
                                stringResource(R.string.dict_show_all, filteredShortcuts.size)
                            },
                            textColor = MaterialTheme.colorScheme.primary
                        ) {
                            showAllShortcuts = !showAllShortcuts
                        }
                    }
                }
                AppleSectionFooter(stringResource(R.string.dict_builtin_triggers_footer))
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.dict_packs_header))
                AppleGroupedSurface {
                    OfflineDictionaryPackManager.availablePacks.forEachIndexed { idx, spec ->
                        if (idx > 0) AppleHairlineDivider(startIndent = 16.dp)
                        val state = packStates[spec.langCode] ?: PackInstallState.NotInstalled
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(spec.displayName, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    val sub = when (state) {
                                        PackInstallState.NotInstalled -> "~${spec.approxSizeKb} KB · Offline"
                                        is PackInstallState.Downloading -> "${(state.progress * 100).roundToInt()}%"
                                        is PackInstallState.Installed -> stringResource(R.string.dict_pack_installed_fmt, state.wordCount)
                                        is PackInstallState.Error -> state.message
                                    }
                                    Text(
                                        text = sub,
                                        fontSize = 12.sp,
                                        color = if (state is PackInstallState.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                when (state) {
                                    is PackInstallState.Downloading -> {
                                        TextButton(onClick = { packManager.cancelDownload(spec.langCode) }) {
                                            Text(stringResource(R.string.dict_pack_stop), fontSize = 12.sp)
                                        }
                                    }
                                    is PackInstallState.Installed -> {
                                        IconButton(
                                            onClick = { packManager.deletePack(spec.langCode) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = stringResource(R.string.dict_cd_delete_word, spec.displayName),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    else -> {
                                        FilledTonalButton(
                                            onClick = { packManager.startDownload(spec) },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                            modifier = Modifier.height(34.dp)
                                        ) {
                                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(stringResource(R.string.dict_pack_download), fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                            if (state is PackInstallState.Downloading) {
                                LinearProgressIndicator(
                                    progress = { state.progress },
                                    modifier = Modifier.fillMaxWidth().height(4.dp)
                                )
                            }
                        }
                    }
                }
                AppleSectionFooter(stringResource(R.string.dict_packs_footer))
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.dict_snippets_header))
                AppleGroupedSurface {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val hasProfilePlaceholders = prefs.personalProfile.fullName.isNotBlank() ||
                            prefs.personalProfile.primaryEmail.isNotBlank()
                        Text(
                            text = stringResource(
                                if (hasProfilePlaceholders) R.string.dict_snippets_profile_ready
                                else R.string.dict_snippets_profile_hint
                            ),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppleInlineField(
                                value = newSnippetTrigger,
                                onValueChange = { newSnippetTrigger = it },
                                placeholder = stringResource(R.string.dict_snippet_trigger_hint),
                                modifier = Modifier.weight(0.4f)
                            )
                            AppleInlineField(
                                value = newSnippetTitle,
                                onValueChange = { newSnippetTitle = it },
                                placeholder = stringResource(R.string.dict_snippet_title_hint),
                                modifier = Modifier.weight(0.6f)
                            )
                        }
                        OutlinedTextField(
                            value = newSnippetBody,
                            onValueChange = { newSnippetBody = it },
                            placeholder = {
                                Text(
                                    stringResource(R.string.dict_snippet_body_hint),
                                    fontSize = 13.sp
                                )
                            },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FilledTonalButton(
                            onClick = {
                                dictionaryStore.addOrUpdateSnippet(
                                    trigger = newSnippetTrigger,
                                    title = newSnippetTitle,
                                    body = newSnippetBody
                                )
                                newSnippetTrigger = ""
                                newSnippetTitle = ""
                                newSnippetBody = ""
                                revision++
                                onDictionaryChanged()
                            },
                            enabled = newSnippetTrigger.isNotBlank() && newSnippetBody.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.dict_save_snippet), fontSize = 13.sp)
                        }
                    }
                    snippets.forEach { snippet ->
                        AppleHairlineDivider(startIndent = 16.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("${snippet.trigger} · ${snippet.title}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = snippet.body,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = {
                                    dictionaryStore.deleteSnippet(snippet.id)
                                    revision++
                                    onDictionaryChanged()
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.dict_cd_delete_snippet, snippet.title),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                AppleSectionFooter(stringResource(R.string.dict_snippets_footer))
            }
        }

        if (learnedWords.isNotEmpty() || voiceCorrections.isNotEmpty() || rejectedWords.isNotEmpty()) {
            item {
                Column {
                    if (learnedWords.isNotEmpty()) {
                        AppleSectionHeader(stringResource(R.string.dict_top_learned_header))
                        AppleGroupedSurface {
                            learnedWords.forEachIndexed { idx, (word, count) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(42.dp)
                                        .padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("$word ($count×)", modifier = Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton(
                                        onClick = {
                                            dictionaryStore.removeLearnedWord(word)
                                            revision++
                                            onDictionaryChanged()
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = stringResource(R.string.dict_cd_remove_word, word),
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                                if (idx < learnedWords.lastIndex) AppleHairlineDivider(startIndent = 16.dp)
                            }
                            if (query.isEmpty() && filteredLearnedWords.size > 12) {
                                AppleHairlineDivider(startIndent = 16.dp)
                                MinimalActionRow(
                                    title = if (showAllLearned) {
                                        stringResource(R.string.dict_show_less)
                                    } else {
                                        stringResource(R.string.dict_show_all, filteredLearnedWords.size)
                                    },
                                    textColor = MaterialTheme.colorScheme.primary
                                ) {
                                    showAllLearned = !showAllLearned
                                }
                            }
                        }
                    }
                    if (voiceCorrections.isNotEmpty()) {
                        if (learnedWords.isNotEmpty()) Spacer(Modifier.height(14.dp))
                        AppleSectionHeader(stringResource(R.string.dict_voice_corrections_header))
                        AppleGroupedSurface {
                            voiceCorrections.forEachIndexed { idx, (heard, corrected) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(42.dp)
                                        .padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "$heard → $corrected",
                                        modifier = Modifier.weight(1f),
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    IconButton(
                                        onClick = {
                                            dictionaryStore.removeVoiceCorrection(heard)
                                            revision++
                                            onDictionaryChanged()
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = stringResource(R.string.dict_cd_remove_word, heard),
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                                if (idx < voiceCorrections.lastIndex) AppleHairlineDivider(startIndent = 16.dp)
                            }
                        }
                        AppleSectionFooter(stringResource(R.string.dict_voice_corrections_footer))
                    }
                    if (rejectedWords.isNotEmpty()) {
                        if (learnedWords.isNotEmpty() || voiceCorrections.isNotEmpty()) Spacer(Modifier.height(14.dp))
                        AppleSectionHeader(stringResource(R.string.dict_ignored_header))
                        AppleGroupedSurface {
                            rejectedWords.forEachIndexed { idx, word ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(42.dp)
                                        .padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(word, modifier = Modifier.weight(1f), fontSize = 14.sp)
                                    TextButton(onClick = {
                                        dictionaryStore.unrejectCorrection(word)
                                        revision++
                                        onDictionaryChanged()
                                    }) {
                                        Text(stringResource(R.string.dict_allow), fontSize = 12.sp)
                                    }
                                }
                                if (idx < rejectedWords.lastIndex) AppleHairlineDivider(startIndent = 16.dp)
                            }
                        }
                    }
                }
            }
        }

        item {
            AppleGroupedSurface {
                MinimalActionRow(
                    title = stringResource(R.string.dict_reset_learned),
                    textColor = MaterialTheme.colorScheme.error
                ) {
                    dictionaryStore.clearLearnedData()
                    revision++
                    onDictionaryChanged()
                    statusMessage = resources.getString(R.string.dict_learned_cleared)
                }
                AppleHairlineDivider(startIndent = 16.dp)
                MinimalActionRow(
                    title = stringResource(R.string.dict_clear_custom),
                    textColor = MaterialTheme.colorScheme.error
                ) {
                    dictionaryStore.clearCustomWords()
                    revision++
                    onDictionaryChanged()
                    statusMessage = resources.getString(R.string.dict_custom_cleared)
                }
            }
        }
    }
}
