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
    }
}

rootProject.name = "Skyr"

// :core  — pure Kotlin (JVM): data model, file store, prompts ported from Yogurt, engine interfaces. Tested without Android.
// :speech — whisper.cpp (Whisper and Parakeet) through the NDK, from the submodule in third_party/ (milestone M2).
// :app   — the Android app: recording service, Compose UI, wiring.
// The notes engine (llama.cpp) arrives as its own module in milestone M3.
include(":core", ":speech", ":app")
