pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        ivy {
            url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download")
            patternLayout {
                artifact("v[revision]/[artifact]-[revision].[ext]")
            }
            metadataSources {
                artifact()
            }
            content {
                includeGroup("com.k2fsa.sherpa")
            }
        }
    }
}

rootProject.name = "Tapwing"
include(":app")
include(":baselineprofile")

// Issue #339: optional Play for On-Device AI (PODAI) AI-pack modules (`play` flavor only).
// Default off so base APK/AAB builds and the `foss` flavor stay free of AI-pack modules until
// device-targeted packs and Play Console setup exist.
// Enable with: -Ptapwing.enablePodai=true [-Ptapwing.podaiPacks=:ai_pack_npu]
val podaiEnabled = providers.gradleProperty("tapwing.enablePodai").orNull.toBoolean()
if (podaiEnabled) {
    val packPathPattern = Regex("^:[A-Za-z0-9_]+(:[A-Za-z0-9_]+)*$")
    val podaiPacks = providers.gradleProperty("tapwing.podaiPacks")
        .orNull
        .orEmpty()
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .ifEmpty { listOf(":ai_pack_npu") }
        .map { if (it.startsWith(":")) it else ":$it" }
        .filter { packPathPattern.matches(it) }

    podaiPacks.forEach { packPath ->
        val packDir = rootDir.resolve(packPath.removePrefix(":").replace(":", "/"))
        if (packDir.resolve("build.gradle.kts").isFile || packDir.resolve("build.gradle").isFile) {
            include(packPath)
        }
    }
}
