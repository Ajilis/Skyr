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
// :app   — the Android app: recording service, Compose UI, wiring.
// Native engines (whisper.cpp, llama.cpp) arrive as their own modules in milestones M2 and M3.
include(":core", ":app")
