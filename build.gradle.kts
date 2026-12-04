// Plugins are declared here once, applied in each module.
// AGP 9 compiles Kotlin itself ("built-in Kotlin"): Android modules don't apply org.jetbrains.kotlin.android.
// Declaring the Kotlin JVM plugin here pins the Kotlin Gradle plugin version for the whole build.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
