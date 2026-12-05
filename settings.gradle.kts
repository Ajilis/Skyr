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
// :speech-armv82 — the same native library built for ARMv8.2 phones (dotprod, fp16), picked at run time.
// :llm — llama.cpp through the NDK, from the submodule in third_party/: the notes model (milestone M3).
// :app   — the Android app: recording service, Compose UI, wiring.
include(":core", ":speech", ":speech-armv82", ":llm", ":app")
