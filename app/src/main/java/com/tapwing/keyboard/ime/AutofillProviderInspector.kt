// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.compose.runtime.Immutable

@Immutable
data class AutofillProviderInfo(
    val packageName: String,
    val serviceName: String,
    val displayName: String,
    val isKnownPasswordManager: Boolean
)

@Immutable
data class AutofillEnvironmentState(
    val inlineSupportedByOs: Boolean,
    val systemAutofillEnabled: Boolean,
    val activeProvider: AutofillProviderInfo?,
    val installedProviders: List<AutofillProviderInfo>,
    val bitwardenInstalled: Boolean,
    val passkeysSupportedByOs: Boolean = false
) {
    val hasActiveProvider: Boolean
        get() = systemAutofillEnabled || activeProvider != null
}

/**
 * Inspects Android's active and installed Autofill / Password Manager services
 * (Bitwarden, Proton Pass, 1Password, KeePassDX, Google Password Manager, etc.)
 * and builds reliable intents for opening the system Autofill / Credential settings.
 */
object AutofillProviderInspector {

    private val KNOWN_PASSWORD_MANAGERS: Map<String, String> = mapOf(
        "com.x8bit.bitwarden" to "Bitwarden",
        "com.x8bit.bitwarden.beta" to "Bitwarden Beta",
        "com.x8bit.bitwarden.dev" to "Bitwarden",
        "proton.android.pass" to "Proton Pass",
        "com.onepassword.android" to "1Password",
        "com.agilebits.onepassword" to "1Password",
        "com.kunzisoft.keepass.free" to "KeePassDX",
        "com.kunzisoft.keepass.libre" to "KeePassDX",
        "com.kunzisoft.keepass.pro" to "KeePassDX",
        "keepass2android.keepass2android" to "Keepass2Android",
        "keepass2android.keepass2android_nonet" to "Keepass2Android Offline",
        "com.dashlane" to "Dashlane",
        "io.enpass.app" to "Enpass",
        "com.nordpass.android.app.password.manager" to "NordPass",
        "com.lastpass.lpandroid" to "LastPass",
        "com.samsung.android.samsungpassautofill" to "Samsung Pass",
        "com.google.android.gms" to "Google Password Manager"
    )

    private val BITWARDEN_PACKAGES = setOf(
        "com.x8bit.bitwarden",
        "com.x8bit.bitwarden.beta",
        "com.x8bit.bitwarden.dev"
    )

    fun inspect(context: Context): AutofillEnvironmentState {
        val inlineSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val autofillManager = runCatching { context.getSystemService(AutofillManager::class.java) }.getOrNull()
        val systemEnabled = runCatching {
            autofillManager?.isEnabled == true || autofillManager?.hasEnabledAutofillServices() == true
        }.getOrDefault(false)

        val installed = queryInstalledProviders(context)
        val activeComponentRaw = runCatching {
            Settings.Secure.getString(context.contentResolver, "autofill_service")
        }.getOrNull()
        val activeProvider = resolveActiveProvider(
            activeComponentFlat = activeComponentRaw,
            installedProviders = installed
        )
        val bitwardenInstalled = installed.any { it.packageName in BITWARDEN_PACKAGES }
        val passkeysSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

        return AutofillEnvironmentState(
            inlineSupportedByOs = inlineSupported,
            systemAutofillEnabled = systemEnabled,
            activeProvider = activeProvider,
            installedProviders = installed,
            bitwardenInstalled = bitwardenInstalled,
            passkeysSupportedByOs = passkeysSupported
        )
    }

    /**
     * Opens Android's Autofill / Credential Provider settings reliably across Android 10–16.
     * Avoids passing Tapwing's own package to `ACTION_REQUEST_SET_AUTOFILL_SERVICE` (which fails
     * because Tapwing is an IME, not an AutofillService).
     */
    fun openSystemAutofillSettings(
        context: Context,
        installedProviders: List<AutofillProviderInfo> = queryInstalledProviders(context)
    ): Boolean {
        val preferredTargetPkg = selectAutofillSettingsTargetPackage(installedProviders)
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                add(Intent("android.settings.CREDENTIAL_PROVIDER"))
            }
            if (!preferredTargetPkg.isNullOrBlank()) {
                add(
                    Intent(
                        Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
                        Uri.parse("package:$preferredTargetPkg")
                    )
                )
            }
            add(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            add(Intent(Settings.ACTION_SETTINGS))
        }
        return intents.any { intent ->
            runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }
    }

    fun launchInstalledBitwarden(context: Context): Boolean {
        val pm = context.packageManager
        for (pkg in BITWARDEN_PACKAGES) {
            val launch = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() ?: continue
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(launch); true }.getOrDefault(false)) {
                return true
            }
        }
        return false
    }

    /**
     * Launches the currently active password manager app (or the highest-priority installed
     * manager such as Bitwarden, Proton Pass, 1Password, or KeePassDX) from the IME context.
     * Falls back to Android's Autofill / Credential settings if no launchable app is present.
     */
    fun launchActiveOrInstalledPasswordManager(context: Context): Boolean {
        val env = inspect(context)
        val pm = context.packageManager
        val candidates = buildList {
            env.activeProvider?.packageName?.let { add(it) }
            env.installedProviders.forEach { add(it.packageName) }
        }.distinct()
        for (pkg in candidates) {
            val launch = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() ?: continue
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(launch); true }.getOrDefault(false)) {
                return true
            }
        }
        return openSystemAutofillSettings(context, env.installedProviders)
    }

    private fun queryInstalledProviders(context: Context): List<AutofillProviderInfo> {
        val pm = context.packageManager
        val intent = Intent("android.service.autofill.AutofillService")
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(intent, 0)
            }
        }.getOrDefault(emptyList())

        return resolved.mapNotNull { info ->
            val serviceInfo = info.serviceInfo ?: return@mapNotNull null
            val pkg = serviceInfo.packageName ?: return@mapNotNull null
            val svc = serviceInfo.name.orEmpty()
            val label = knownNameForPackage(pkg)
                ?: runCatching { info.loadLabel(pm).toString().trim() }.getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                ?: pkg
            AutofillProviderInfo(
                packageName = pkg,
                serviceName = svc,
                displayName = label,
                isKnownPasswordManager = isKnownPasswordManagerPackage(pkg)
            )
        }.distinctBy { it.packageName }
            .sortedWith(
                compareByDescending<AutofillProviderInfo> { it.packageName in BITWARDEN_PACKAGES }
                    .thenByDescending { it.isKnownPasswordManager }
                    .thenBy { it.displayName.lowercase() }
            )
    }

    internal fun knownNameForPackage(packageName: String): String? =
        KNOWN_PASSWORD_MANAGERS[packageName]

    internal fun isKnownPasswordManagerPackage(packageName: String): Boolean =
        packageName in KNOWN_PASSWORD_MANAGERS

    internal fun resolveActiveProvider(
        activeComponentFlat: String?,
        installedProviders: List<AutofillProviderInfo>
    ): AutofillProviderInfo? {
        if (activeComponentFlat.isNullOrBlank()) return null
        val parsed = ComponentName.unflattenFromString(activeComponentFlat)
        val pkg = parsed?.packageName ?: activeComponentFlat.substringBefore('/').takeIf { it.isNotBlank() } ?: return null
        val svc = parsed?.className ?: activeComponentFlat.substringAfter('/', "")
        installedProviders.firstOrNull { it.packageName == pkg }?.let { return it }
        return AutofillProviderInfo(
            packageName = pkg,
            serviceName = svc,
            displayName = knownNameForPackage(pkg) ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() },
            isKnownPasswordManager = isKnownPasswordManagerPackage(pkg)
        )
    }

    internal fun selectAutofillSettingsTargetPackage(
        installedProviders: List<AutofillProviderInfo>
    ): String? {
        installedProviders.firstOrNull { it.packageName in BITWARDEN_PACKAGES }?.let { return it.packageName }
        installedProviders.firstOrNull { it.isKnownPasswordManager }?.let { return it.packageName }
        return installedProviders.firstOrNull()?.packageName
    }
}
