// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ui.theme.TapwingMotion
import com.tapwing.keyboard.data.PersonalProfile
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.ime.AutofillEnvironmentState
import com.tapwing.keyboard.ime.AutofillProviderInspector
import com.tapwing.keyboard.ime.InlineAutofillCoordinator
import com.tapwing.keyboard.ime.InlineAutofillStatus
import com.tapwing.keyboard.ui.keyboard.title

@Composable
internal fun AutofillSettingsScreen(
    prefs: TapwingPrefs,
    hasAutofillProvider: Boolean,
    autofillEnv: AutofillEnvironmentState = AutofillProviderInspector.inspect(LocalContext.current),
    dictionaryStore: AdaptiveDictionaryStore,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val context = LocalContext.current
    val runtimeDiag by InlineAutofillCoordinator.diagnostics.collectAsState()
    val profile = prefs.personalProfile
    var firstName by remember(profile.firstName) { mutableStateOf(profile.firstName) }
    var lastName by remember(profile.lastName) { mutableStateOf(profile.lastName) }
    var birthDate by remember(profile.birthDate) { mutableStateOf(profile.birthDate) }
    var street by remember(profile.street) { mutableStateOf(profile.street) }
    var postalCode by remember(profile.postalCode) { mutableStateOf(profile.postalCode) }
    var city by remember(profile.city) { mutableStateOf(profile.city) }
    var country by remember(profile.country) { mutableStateOf(profile.country) }
    var company by remember(profile.company) { mutableStateOf(profile.company) }
    var website by remember(profile.website) { mutableStateOf(profile.website) }
    var newEmail by remember { mutableStateOf("") }
    var newPhone by remember { mutableStateOf("") }
    var addressExpanded by rememberSaveable {
        mutableStateOf(profile.street.isNotBlank() || profile.postalCode.isNotBlank() || profile.city.isNotBlank() || profile.company.isNotBlank())
    }
    var browserTipExpanded by rememberSaveable { mutableStateOf(false) }
    var autofillDetailsExpanded by rememberSaveable {
        mutableStateOf(!(autofillEnv.inlineSupportedByOs && autofillEnv.hasActiveProvider && prefs.inlineAutofillEnabled))
    }
    var learnedRevision by remember { mutableIntStateOf(0) }
    val learnedValues = remember(learnedRevision) { dictionaryStore.listLearnedProfileValues() }
    var showAutoLearnOptInDialog by remember { mutableStateOf(false) }

    fun saveProfile(transform: (PersonalProfile) -> PersonalProfile) {
        onUpdatePrefs { current ->
            val updated = transform(current.personalProfile)
            current.copy(
                personalProfile = updated,
                snippetUserName = updated.fullName,
                snippetUserEmail = updated.primaryEmail
            )
        }
    }

    val latestProfileFields by rememberUpdatedState(
        Triple(
            Triple(firstName, lastName, birthDate),
            Triple(street, postalCode, city),
            Triple(country, company, website)
        )
    )
    val latestPersistedProfile by rememberUpdatedState(profile)
    val latestOnUpdatePrefs by rememberUpdatedState(onUpdatePrefs)

    fun flushDraftProfileFieldsIfDirty() {
        val (identity, addr, org) = latestProfileFields
        val persisted = latestPersistedProfile
        if (identity.first != persisted.firstName ||
            identity.second != persisted.lastName ||
            identity.third != persisted.birthDate ||
            addr.first != persisted.street ||
            addr.second != persisted.postalCode ||
            addr.third != persisted.city ||
            org.first != persisted.country ||
            org.second != persisted.company ||
            org.third != persisted.website
        ) {
            latestOnUpdatePrefs { current ->
                val updated = current.personalProfile.copy(
                    firstName = identity.first,
                    lastName = identity.second,
                    birthDate = identity.third,
                    street = addr.first,
                    postalCode = addr.second,
                    city = addr.third,
                    country = org.first,
                    company = org.second,
                    website = org.third
                )
                current.copy(
                    personalProfile = updated,
                    snippetUserName = updated.fullName,
                    snippetUserEmail = updated.primaryEmail
                )
            }
        }
    }

    LaunchedEffect(firstName, lastName, birthDate, street, postalCode, city, country, company, website) {
        delay(400L)
        flushDraftProfileFieldsIfDirty()
    }

    DisposableEffect(Unit) {
        onDispose { flushDraftProfileFieldsIfDirty() }
    }

    if (showAutoLearnOptInDialog) {
        AlertDialog(
            onDismissRequest = { showAutoLearnOptInDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.profile_autolearn_dialog_title),
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.profile_autolearn_dialog_body),
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                Button(onClick = {
                    showAutoLearnOptInDialog = false
                    onUpdatePrefs { it.copy(smartProfileAutoLearn = true, profileAutoLearnNoticeSeen = true) }
                }) {
                    Text(stringResource(R.string.profile_enable_btn))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAutoLearnOptInDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    val liveAge = remember(birthDate) { PersonalProfile(birthDate = birthDate).computedAgeYears() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        if (!prefs.profileAutoLearnNoticeSeen && learnedValues.isNotEmpty()) {
            item {
                Column {
                    AppleSectionHeader(stringResource(R.string.profile_notice_header))
                    AppleGroupedSurface {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.profile_notice_body),
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = {
                                    dictionaryStore.clearAllLearnedProfileValues()
                                    learnedRevision++
                                    onUpdatePrefs { it.copy(profileAutoLearnNoticeSeen = true) }
                                }) {
                                    Text(stringResource(R.string.profile_clear_all))
                                }
                                TextButton(onClick = {
                                    onUpdatePrefs { it.copy(profileAutoLearnNoticeSeen = true) }
                                }) {
                                    Text(stringResource(R.string.profile_keep_dismiss))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 1. Android Password Manager, Passkeys & Inline Autofill
        item {
            val activeProvider = autofillEnv.activeProvider
            val osOk = autofillEnv.inlineSupportedByOs
            val providerOk = autofillEnv.hasActiveProvider
            val imeInlineOk = osOk && prefs.inlineAutofillEnabled
            val passkeysOk = autofillEnv.passkeysSupportedByOs && providerOk
            val fullyReady = osOk && providerOk && prefs.inlineAutofillEnabled
            val sectionTitle = when {
                activeProvider != null -> stringResource(R.string.autofill_active_provider_fmt, activeProvider.displayName)
                hasAutofillProvider -> stringResource(R.string.autofill_active)
                else -> stringResource(R.string.autofill_inactive)
            }
            val heroTitle = when {
                fullyReady && activeProvider != null -> stringResource(R.string.autofill_hero_ready_title, activeProvider.displayName)
                fullyReady -> stringResource(R.string.autofill_hero_ready_generic)
                providerOk && !prefs.inlineAutofillEnabled -> stringResource(R.string.autofill_hero_paused_title)
                else -> stringResource(R.string.autofill_hero_setup_title)
            }
            val heroSubtitle = when {
                fullyReady -> stringResource(R.string.autofill_hero_ready_subtitle)
                providerOk && !prefs.inlineAutofillEnabled -> stringResource(R.string.autofill_hero_paused_subtitle)
                else -> stringResource(R.string.autofill_hero_setup_subtitle)
            }
            val badgeContainer = if (fullyReady) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            }
            val badgeContent = if (fullyReady) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            }
            val runtimeText = when (runtimeDiag.status) {
                InlineAutofillStatus.DISPLAYING -> stringResource(
                    R.string.autofill_diag_runtime_showing,
                    runtimeDiag.lastInflatedCount,
                    runtimeDiag.lastPinnedCount
                )
                InlineAutofillStatus.REQUESTED -> stringResource(R.string.autofill_diag_runtime_requested)
                InlineAutofillStatus.EMPTY_RESPONSE -> stringResource(R.string.autofill_diag_runtime_empty)
                InlineAutofillStatus.INFLATE_FAILED -> stringResource(R.string.autofill_diag_runtime_failed)
                InlineAutofillStatus.DISABLED -> stringResource(R.string.autofill_diag_runtime_disabled)
                InlineAutofillStatus.UNSUPPORTED -> stringResource(R.string.autofill_requires_android_11)
                InlineAutofillStatus.IDLE -> stringResource(R.string.autofill_diag_runtime_idle)
            }

            Column {
                AppleSectionHeader(sectionTitle)
                AppleGroupedSurface {
                    // Hero Status Header
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(badgeContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (fullyReady) Icons.Rounded.VerifiedUser else Icons.Rounded.Key,
                                    contentDescription = null,
                                    tint = badgeContent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = heroTitle,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = heroSubtitle,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Subtle local-only privacy pill
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = stringResource(R.string.autofill_privacy_chip),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Quick-Action Pill Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    AutofillProviderInspector.openSystemAutofillSettings(context, autofillEnv.installedProviders)
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        if (providerOk) R.string.autofill_action_system_settings
                                        else R.string.autofill_action_choose_provider
                                    ),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (autofillEnv.bitwardenInstalled) {
                                OutlinedButton(
                                    onClick = { AutofillProviderInspector.launchInstalledBitwarden(context) },
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Box(modifier = Modifier.size(6.dp))
                                    Text(
                                        text = stringResource(R.string.autofill_open_bitwarden),
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(stringResource(R.string.autofill_inline_toggle), prefs.inlineAutofillEnabled) { enabled ->
                            onUpdatePrefs { it.copy(inlineAutofillEnabled = enabled) }
                        }
                    }

                    AppleHairlineDivider(startIndent = 16.dp)
                    SettingsDisclosure(
                        title = stringResource(R.string.autofill_details_toggle),
                        expanded = autofillDetailsExpanded
                    ) {
                        autofillDetailsExpanded = !autofillDetailsExpanded
                    }
                    AnimatedVisibility(
                        visible = autofillDetailsExpanded,
                        enter = fadeIn(TapwingMotion.fastEffects()) + expandVertically(TapwingMotion.defaultSpatial()),
                        exit = fadeOut(TapwingMotion.fastEffects()) + shrinkVertically(TapwingMotion.fastSpatial())
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AutofillDiagnosticRow(
                                    ok = osOk,
                                    label = stringResource(R.string.autofill_diag_os_support),
                                    detail = if (osOk) stringResource(R.string.autofill_diag_ok) else stringResource(R.string.autofill_requires_android_11)
                                )
                                AutofillDiagnosticRow(
                                    ok = providerOk,
                                    label = stringResource(R.string.autofill_diag_system_provider),
                                    detail = activeProvider?.displayName
                                        ?: if (providerOk) stringResource(R.string.autofill_diag_ok)
                                        else stringResource(R.string.autofill_diag_none_selected)
                                )
                                AutofillDiagnosticRow(
                                    ok = imeInlineOk,
                                    label = stringResource(R.string.autofill_diag_ime_channel),
                                    detail = runtimeText
                                )
                                AutofillDiagnosticRow(
                                    ok = passkeysOk,
                                    label = stringResource(R.string.autofill_diag_passkeys_label),
                                    detail = when {
                                        !autofillEnv.passkeysSupportedByOs -> stringResource(R.string.autofill_diag_passkeys_needs_android_14)
                                        providerOk -> stringResource(R.string.autofill_diag_passkeys_ready)
                                        else -> stringResource(R.string.autofill_diag_passkeys_choose_provider)
                                    }
                                )
                                if (autofillEnv.installedProviders.isNotEmpty()) {
                                    Text(
                                        text = stringResource(
                                            R.string.autofill_diag_detected_apps,
                                            autofillEnv.installedProviders.joinToString(", ") { it.displayName }
                                        ),
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            AppleHairlineDivider(startIndent = 16.dp)
                            SettingsDisclosure(
                                title = stringResource(R.string.autofill_browser_tip_title),
                                expanded = browserTipExpanded
                            ) {
                                browserTipExpanded = !browserTipExpanded
                            }
                            AnimatedVisibility(
                                visible = browserTipExpanded,
                                enter = fadeIn(TapwingMotion.fastEffects()) + expandVertically(TapwingMotion.defaultSpatial()),
                                exit = fadeOut(TapwingMotion.fastEffects()) + shrinkVertically(TapwingMotion.fastSpatial())
                            ) {
                                Text(
                                    text = stringResource(R.string.autofill_browser_tip_body),
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                                )
                            }

                            AppleHairlineDivider(startIndent = 16.dp)
                            MinimalActionRow(stringResource(R.string.autofill_bitwarden_help), MaterialTheme.colorScheme.primary) {
                                context.openSettingsLink("https://bitwarden.com/help/auto-fill-android/")
                            }
                        }
                    }
                }
                AppleSectionFooter(stringResource(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) R.string.autofill_help else R.string.autofill_requires_android_11
                ))
            }
        }

        // 2. Smart-Fill & Dynamic Auto-Detection controls
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.profile_smartfill_header))
                AppleGroupedSurface {
                    MinimalToggleRow(
                        title = stringResource(R.string.profile_suggestions_strip),
                        checked = prefs.smartFillEnabled
                    ) { enabled ->
                        onUpdatePrefs { it.copy(smartFillEnabled = enabled) }
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = stringResource(R.string.profile_autodetect_optin),
                        checked = prefs.smartProfileAutoLearn
                    ) { enabled ->
                        if (enabled) {
                            showAutoLearnOptInDialog = true
                        } else {
                            onUpdatePrefs { it.copy(smartProfileAutoLearn = false) }
                        }
                    }
                }
                AppleSectionFooter(stringResource(R.string.profile_smartfill_footer))
            }
        }

        // 3. Core Personal Profile (Name, Birthday + live Age, Emails, Phones)
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.profile_personal_header))
                AppleGroupedSurface {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = stringResource(R.string.profile_first_name),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                AppleInlineField(
                                    value = firstName,
                                    onValueChange = { firstName = it },
                                    placeholder = stringResource(R.string.profile_first_name_hint)
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = stringResource(R.string.profile_last_name),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                AppleInlineField(
                                    value = lastName,
                                    onValueChange = { lastName = it },
                                    placeholder = stringResource(R.string.profile_last_name_hint)
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.profile_birthdate),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (liveAge != null) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer
                                    ) {
                                        Text(
                                            text = stringResource(R.string.profile_age_auto_fmt, liveAge),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            AppleInlineField(
                                value = birthDate,
                                onValueChange = { birthDate = it },
                                placeholder = stringResource(R.string.profile_birthdate_hint)
                            )
                        }

                        AppleHairlineDivider(startIndent = 0.dp)

                        // Multiple Email Addresses
                        Text(
                            text = stringResource(R.string.profile_emails),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        profile.emails.forEachIndexed { idx, email ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = email,
                                    fontSize = 14.sp,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                IconButton(
                                    onClick = {
                                        saveProfile { p -> p.copy(emails = p.emails.filterIndexed { i, _ -> i != idx }) }
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.cd_delete),
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                AppleInlineField(
                                    value = newEmail,
                                    onValueChange = { newEmail = it },
                                    placeholder = stringResource(R.string.profile_email_hint)
                                )
                            }
                            FilledTonalButton(
                                enabled = newEmail.trim().contains("@"),
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                onClick = {
                                    val clean = newEmail.trim()
                                    if (clean.contains("@")) {
                                        saveProfile { p -> p.copy(emails = (p.emails + clean).distinctBy { it.lowercase() }) }
                                        newEmail = ""
                                    }
                                }
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }

                        AppleHairlineDivider(startIndent = 0.dp)

                        // Multiple Phone Numbers
                        Text(
                            text = stringResource(R.string.profile_phones),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        profile.phones.forEachIndexed { idx, phone ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = phone,
                                    fontSize = 14.sp,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                IconButton(
                                    onClick = {
                                        saveProfile { p -> p.copy(phones = p.phones.filterIndexed { i, _ -> i != idx }) }
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.cd_delete),
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                AppleInlineField(
                                    value = newPhone,
                                    onValueChange = { newPhone = it },
                                    placeholder = stringResource(R.string.profile_phone_hint)
                                )
                            }
                            FilledTonalButton(
                                enabled = newPhone.count(Char::isDigit) >= 6,
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                onClick = {
                                    val clean = newPhone.trim()
                                    if (clean.count(Char::isDigit) >= 6) {
                                        saveProfile { p -> p.copy(phones = (p.phones + clean).distinct()) }
                                        newPhone = ""
                                    }
                                }
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // 4. Collapsible Address, Company & Website section (keeps screen sleek & uncluttered)
        item {
            AppleGroupedSurface {
                SettingsDisclosure(
                    title = stringResource(R.string.profile_address_disclosure),
                    expanded = addressExpanded
                ) {
                    addressExpanded = !addressExpanded
                }
                AnimatedVisibility(
                    visible = addressExpanded,
                    enter = fadeIn(TapwingMotion.fastEffects()) + expandVertically(TapwingMotion.defaultSpatial()),
                    exit = fadeOut(TapwingMotion.fastEffects()) + shrinkVertically(TapwingMotion.fastSpatial())
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AppleHairlineDivider(startIndent = 0.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.profile_street), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            AppleInlineField(
                                value = street,
                                onValueChange = { street = it },
                                placeholder = stringResource(R.string.profile_street_hint)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(modifier = Modifier.weight(0.42f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.profile_postal), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                AppleInlineField(
                                    value = postalCode,
                                    onValueChange = { postalCode = it },
                                    placeholder = "10115"
                                )
                            }
                            Column(modifier = Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.profile_city), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                AppleInlineField(
                                    value = city,
                                    onValueChange = { city = it },
                                    placeholder = "Berlin"
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.profile_country), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                AppleInlineField(
                                    value = country,
                                    onValueChange = { country = it },
                                    placeholder = stringResource(R.string.profile_country_hint)
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.profile_company), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                AppleInlineField(
                                    value = company,
                                    onValueChange = { company = it },
                                    placeholder = stringResource(R.string.profile_optional)
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.profile_website), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            AppleInlineField(
                                value = website,
                                onValueChange = { website = it },
                                placeholder = "https://..."
                            )
                        }
                    }
                }
            }
        }

        // 5. Dynamically auto-detected values (1-tap promote into profile or delete)
        if (learnedValues.isNotEmpty()) {
            item {
                Column {
                    AppleSectionHeader(stringResource(R.string.profile_autodetected_header))
                    AppleGroupedSurface {
                        val entries = learnedValues.entries.flatMap { (type, vals) -> vals.map { type to it } }.take(12)
                        entries.forEachIndexed { index, (fieldType, value) ->
                            if (index > 0) AppleHairlineDivider(startIndent = 16.dp)
                            val typeLabel = when (fieldType) {
                                SmartFieldType.FIRST_NAME -> stringResource(R.string.profile_first_name)
                                SmartFieldType.LAST_NAME -> stringResource(R.string.profile_last_name)
                                SmartFieldType.FULL_NAME -> stringResource(R.string.profile_type_name)
                                SmartFieldType.EMAIL -> "E-Mail"
                                SmartFieldType.PHONE -> stringResource(R.string.profile_type_phone)
                                SmartFieldType.STREET_ADDRESS -> stringResource(R.string.profile_type_address)
                                SmartFieldType.POSTAL_CODE -> stringResource(R.string.profile_type_zip)
                                SmartFieldType.CITY -> stringResource(R.string.profile_city)
                                SmartFieldType.BIRTHDATE -> stringResource(R.string.profile_birthdate)
                                SmartFieldType.COMPANY -> stringResource(R.string.profile_company)
                                else -> fieldType.name
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(value, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(typeLabel, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(
                                    onClick = {
                                        saveProfile { p ->
                                            when (fieldType) {
                                                SmartFieldType.EMAIL -> p.copy(emails = (p.emails + value).distinctBy { it.lowercase() })
                                                SmartFieldType.PHONE -> p.copy(phones = (p.phones + value).distinct())
                                                SmartFieldType.FIRST_NAME -> p.copy(firstName = value)
                                                SmartFieldType.LAST_NAME -> p.copy(lastName = value)
                                                SmartFieldType.FULL_NAME -> {
                                                    val parts = value.split(' ').filter { it.isNotBlank() }
                                                    if (parts.size >= 2) p.copy(firstName = parts.first(), lastName = parts.drop(1).joinToString(" "))
                                                    else p.copy(firstName = value)
                                                }
                                                SmartFieldType.STREET_ADDRESS -> p.copy(street = value)
                                                SmartFieldType.POSTAL_CODE -> p.copy(postalCode = value)
                                                SmartFieldType.CITY -> p.copy(city = value)
                                                SmartFieldType.BIRTHDATE -> p.copy(birthDate = value)
                                                SmartFieldType.COMPANY -> p.copy(company = value)
                                                else -> p
                                            }
                                        }
                                        dictionaryStore.removeLearnedProfileValue(fieldType, value)
                                        learnedRevision++
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(stringResource(R.string.btn_save), fontSize = 12.sp)
                                }
                                IconButton(
                                    onClick = {
                                        dictionaryStore.removeLearnedProfileValue(fieldType, value)
                                        learnedRevision++
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.cd_delete),
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalActionRow(
                            title = stringResource(R.string.profile_clear_learned),
                            textColor = MaterialTheme.colorScheme.error
                        ) {
                            dictionaryStore.clearAllLearnedProfileValues()
                            learnedRevision++
                        }
                    }
                    AppleSectionFooter(stringResource(R.string.profile_learned_footer))
                }
            }
        }
    }
}

@Composable
private fun AutofillDiagnosticRow(
    ok: Boolean,
    label: String,
    detail: String
) {
    val tint = if (ok) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                text = detail,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
