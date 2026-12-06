// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReleaseProguardRulesTest {

    @Test
    fun proguardRulesKeepComponentRegistrarConstructorsAndMlKitInternals() {
        val proguardFile = listOf(
            File("app/proguard-rules.pro"),
            File("proguard-rules.pro")
        ).firstOrNull { it.isFile }
        assertTrue("app/proguard-rules.pro not found", proguardFile != null)
        val rules = proguardFile!!.readText()

        assertTrue(
            "ComponentRegistrar keep rule must exist",
            "-keep class * implements com.google.firebase.components.ComponentRegistrar" in rules
        )
        assertTrue(
            "ComponentRegistrar public <init>() must be kept for R8 full mode",
            "public <init>();" in rules
        )
        assertTrue(
            "ComponentRegistrar getComponents() must be kept for R8 full mode",
            "java.util.List getComponents();" in rules
        )
        assertTrue(
            "ML Kit common internals must be kept",
            "-keep class com.google.mlkit.common.internal.** { *; }" in rules
        )
        assertTrue(
            "ML Kit vision common internals must be kept",
            "-keep class com.google.mlkit.vision.common.internal.** { *; }" in rules
        )
        assertTrue(
            "ML Kit vision text must be kept",
            "-keep class com.google.mlkit.vision.text.** { *; }" in rules
        )
        assertTrue(
            "ML Kit GenAI must be kept",
            "-keep class com.google.mlkit.genai.** { *; }" in rules
        )
        assertTrue(
            "LiteRT-LM must be kept",
            "-keep class com.google.ai.edge.litertlm.** { *; }" in rules
        )
        assertTrue(
            "RoomDatabase constructors must be kept for R8 full mode",
            "-keep class * extends androidx.room.RoomDatabase" in rules
        )
        assertTrue(
            "Startup Initializer must be kept for R8 full mode",
            "-keep class * implements androidx.startup.Initializer" in rules
        )
    }
}
