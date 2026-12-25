// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.StorageMigration
import com.tapwing.keyboard.settings.ONLINE_PRIVACY_URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ManifestAndPrivacyComplianceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun manifestDoesNotDeclareBroadMediaOrStoragePermissions() {
        val manifestFile = locateFile("app/src/main/AndroidManifest.xml", "src/main/AndroidManifest.xml")
        assertTrue("Could not locate AndroidManifest.xml", manifestFile != null)

        val xml = manifestFile!!.readText()
        assertFalse("READ_MEDIA_IMAGES must not be declared", "READ_MEDIA_IMAGES" in xml)
        assertFalse("READ_EXTERNAL_STORAGE must not be declared", "READ_EXTERNAL_STORAGE" in xml)
        assertFalse("READ_MEDIA_VISUAL_USER_SELECTED must not be declared", "READ_MEDIA_VISUAL_USER_SELECTED" in xml)
        assertFalse("CAMERA must not be declared", "android.permission.CAMERA" in xml)
        assertTrue(
            "Manifest must declare android:dataExtractionRules",
            """android:dataExtractionRules="@xml/data_extraction_rules"""" in xml
        )
    }

    @Test
    fun dataExtractionRulesIncludeOnlySmallPersonalDataForRestore() {
        val manifestFile = locateFile("app/src/main/AndroidManifest.xml", "src/main/AndroidManifest.xml")
        assertTrue("Could not locate AndroidManifest.xml", manifestFile != null)
        val manifest = manifestFile!!.readText()
        assertTrue("Auto Backup must be enabled for reinstall restore", """android:allowBackup="true"""" in manifest)
        assertTrue(
            "Manifest must reference legacy backup rules",
            """android:fullBackupContent="@xml/backup_rules"""" in manifest
        )

        val rulesFile = locateFile(
            "app/src/main/res/xml/data_extraction_rules.xml",
            "src/main/res/xml/data_extraction_rules.xml"
        )
        assertTrue("Could not locate data_extraction_rules.xml", rulesFile != null)
        val xml = rulesFile!!.readText()
        assertTrue("Expected <cloud-backup> section", "<cloud-backup>" in xml)
        assertTrue("Expected <device-transfer> section", "<device-transfer>" in xml)
        // Included: settings DataStore, learned dictionary, stats, profile, key escrow.
        assertTrue("tapwing_preferences.preferences_pb" in xml)
        assertTrue("tapwing_dictionary_state.json" in xml)
        assertTrue("tapwing_typing_stats.json" in xml)
        assertTrue("tapwing_personal_profile_secure.xml" in xml)
        assertTrue("tapwing_key_escrow.xml" in xml)
        // Never included: downloaded models (quota) and clipboard history (privacy).
        // Includes are allowlist-style, so anything not listed stays out.
        assertFalse("tapwing_models" in xml)
        assertFalse("tapwing_clipboard_history.json" in xml)
        assertFalse("tapwing_secure_keys" in xml)
    }

    @Test
    fun appBundleDisablesLanguageSplitsForInAppLocaleSwitching() {
        val gradleFile = locateFile("app/build.gradle.kts", "build.gradle.kts")
        assertTrue("Could not locate app/build.gradle.kts", gradleFile != null)
        val kts = gradleFile!!.readText()
        assertTrue("Expected enableSplit = false for AAB languages", "enableSplit = false" in kts)
    }

    @Test
    fun inputMethodXmlRegistersStylusHandwritingWithoutConnectionlessClaim() {
        // Issue #365: only the registration, gesture handling is #366.
        // android:supportsStylusHandwriting lives on the <input-method>
        // element (API 33+); the manifest only wires android.view.im ->
        // @xml/method, so there is no manifest attribute to set.
        val methodFile = locateFile(
            "app/src/main/res/xml/method.xml",
            "src/main/res/xml/method.xml"
        )
        assertTrue("Could not locate method.xml", methodFile != null)
        val xml = methodFile!!.readText()
        assertTrue(
            "method.xml must register stylus handwriting",
            """android:supportsStylusHandwriting="true"""" in xml
        )
        assertFalse(
            "Connectionless handwriting must not be claimed before #366 implements it",
            "supportsConnectionlessStylusHandwriting" in xml
        )
        val manifestFile = locateFile("app/src/main/AndroidManifest.xml", "src/main/AndroidManifest.xml")
        assertTrue("Could not locate AndroidManifest.xml", manifestFile != null)
        assertTrue(
            "Manifest must wire android.view.im to @xml/method",
            """android:name="android.view.im"""" in manifestFile!!.readText()
        )
    }

    @Test
    fun networkSecurityConfigAllowsIpv6Loopback() {
        val netSecFile = locateFile(
            "app/src/main/res/xml/network_security_config.xml",
            "src/main/res/xml/network_security_config.xml"
        )
        assertTrue("Could not locate network_security_config.xml", netSecFile != null)
        val xml = netSecFile!!.readText()
        assertTrue("Expected ::1 loopback entry", ">::1<" in xml)
    }

    @Test
    fun networkSecurityConfigKeepsCertificateTransparencyDefaultAndLoopbackOnlyCleartext() {
        // Issue #355 (Android 17 / API 37): CT is enabled by default for
        // HTTPS. Nothing here may disable it, and cleartext stays loopback-only.
        val netSecFile = locateFile(
            "app/src/main/res/xml/network_security_config.xml",
            "src/main/res/xml/network_security_config.xml"
        )
        assertTrue("Could not locate network_security_config.xml", netSecFile != null)
        // Strip comments first: the audit comment names the forbidden
        // constructs (e.g. pin-set) in prose and must not trip the checks.
        val xml = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
            .replace(netSecFile!!.readText(), "")
        // Base config: HTTPS only, system trust store only.
        assertTrue("base-config must forbid cleartext", """<base-config cleartextTrafficPermitted="false">""" in xml)
        assertTrue("base-config must trust only system certificates", """<certificates src="system" />""" in xml)
        // No pin-set (would replace CT trust policy) and no debug user certs.
        assertFalse("pin-set would override the Android 17 CT default", "<pin-set" in xml)
        assertFalse("debug-overrides must not allow user certificates", "<debug-overrides" in xml)
        assertFalse("user trust anchors must not be allowed", """<certificates src="user" />""" in xml)
        // Cleartext allowlist must be exactly the three loopback hosts.
        val cleartextDomains = Regex("""<domain[^>]*>([^<]+)</domain>""").findAll(xml)
            .map { it.groupValues[1].trim() }.toList()
        assertEquals(
            "Cleartext must be loopback-only (localhost, 127.0.0.1, ::1)",
            listOf("localhost", "127.0.0.1", "::1"),
            cleartextDomains
        )
        val manifestFile = locateFile("app/src/main/AndroidManifest.xml", "src/main/AndroidManifest.xml")
        assertTrue("Could not locate AndroidManifest.xml", manifestFile != null)
        assertTrue(
            "Manifest must set usesCleartextTraffic=false",
            """android:usesCleartextTraffic="false"""" in manifestFile!!.readText()
        )
    }

    @Test
    fun secureDeleteAlsoWipesSiblingTmpFile() {
        val target = File(tempFolder.root, "sensitive.json").apply { writeText("secret") }
        val siblingTmp = File(tempFolder.root, "sensitive.json.tmp").apply { writeText("temp-secret") }

        assertTrue(StorageMigration.secureDelete(target))
        assertFalse(target.exists())
        assertFalse(siblingTmp.exists())
    }

    private fun locateFile(vararg candidates: String): File? =
        candidates.map(::File).firstOrNull { it.isFile }

    @Test
    fun cloudProvidersRequireExplicitPerProviderConsent() {
        val noConsent = emptySet<String>()
        assertTrue(CloudProviderPolicy.hasConsent(noConsent, AiProviderType.LOCAL_RULES))
        assertTrue(CloudProviderPolicy.hasConsent(noConsent, AiProviderType.LOCAL_LLM))
        assertTrue(CloudProviderPolicy.hasConsent(noConsent, AiProviderType.GEMINI_NANO))

        val cloudProviders = listOf(
            AiProviderType.GEMINI_API,
            AiProviderType.GROQ_API,
            AiProviderType.OPENROUTER_API,
            AiProviderType.XAI_API,
            AiProviderType.OPENAI_COMPATIBLE
        )
        cloudProviders.forEach { provider ->
            assertFalse("$provider should require consent", CloudProviderPolicy.hasConsent(noConsent, provider))
            assertTrue(
                "$provider should allow after consent",
                CloudProviderPolicy.hasConsent(setOf(provider.name), provider)
            )
        }
    }

    @Test
    fun privacyPolicyUrlUsesOfficialPagesDomainAndNoWorkersDevUrlsRemain() {
        assertEquals("https://tapwing.pages.dev/privacy", ONLINE_PRIVACY_URL)

        val mainDir = requireNotNull(listOf(File("app/src/main"), File("src/main")).firstOrNull { it.isDirectory }) {
            "Could not locate app/src/main directory"
        }
        val offenders = mainDir.walkTopDown()
            .filter { it.isFile }
            .filter { file ->
                val text = runCatching { file.readText() }.getOrDefault("")
                "workers.dev" in text
            }
            .map { it.path }
            .toList()
        assertTrue("Unexpected workers.dev URLs found under app/src/main: $offenders", offenders.isEmpty())
    }

    @Test
    fun isolatedAiServiceIsNonExportedInDedicatedProcessAndNoServiceExportsWithoutPermission() {
        val manifestFile = locateFile("app/src/main/AndroidManifest.xml", "src/main/AndroidManifest.xml")
        assertTrue("Could not locate AndroidManifest.xml", manifestFile != null)

        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val doc = factory.newDocumentBuilder().parse(manifestFile)
        val androidNs = "http://schemas.android.com/apk/res/android"
        val services = doc.getElementsByTagName("service")

        var foundIsolatedService = false
        for (i in 0 until services.length) {
            val node = services.item(i) as org.w3c.dom.Element
            val name = node.getAttributeNS(androidNs, "name")
            val exported = node.getAttributeNS(androidNs, "exported")
            val permission = node.getAttributeNS(androidNs, "permission")
            val process = node.getAttributeNS(androidNs, "process")

            if (exported == "true") {
                assertTrue(
                    "Exported service $name must declare android:permission",
                    permission.isNotBlank()
                )
            }

            if (name == ".ai.IsolatedAiService" || name == "com.tapwing.keyboard.ai.IsolatedAiService") {
                foundIsolatedService = true
                assertEquals("IsolatedAiService must not be exported", "false", exported)
                assertEquals("IsolatedAiService must run in :ai process", ":ai", process)
                assertEquals(
                    "IsolatedAiService must not declare any intent-filter",
                    0,
                    node.getElementsByTagName("intent-filter").length
                )
            }
        }
        assertTrue("Manifest must declare IsolatedAiService", foundIsolatedService)

        val aidlFile = locateFile(
            "app/src/main/aidl/com/tapwing/keyboard/ai/IAiInferenceService.aidl",
            "src/main/aidl/com/tapwing/keyboard/ai/IAiInferenceService.aidl"
        )
        assertTrue("Could not locate IAiInferenceService.aidl", aidlFile != null)
        assertTrue(
            "IAiInferenceService.aidl must declare interface IAiInferenceService",
            "interface IAiInferenceService" in aidlFile!!.readText()
        )
    }
}
