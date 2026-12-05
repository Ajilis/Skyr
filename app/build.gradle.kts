plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.ajilis.skyr"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.ajilis.skyr"
        // Android 12: on-device models need a recent phone anyway, and it keeps the code free of older-version branches.
        minSdk = 31
        targetSdk = 36
        // Each CI build counts one more than the last, so Android sees it as an update; a build on a computer is 1.
        val run = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull()
        versionCode = run ?: 1
        versionName = if (run != null) "0.4.$run" else "0.4-dev"
    }

    signingConfigs {
        // The same key for every debug build, on CI and on any computer: Android installs a new build over the old
        // one and keeps the meetings and the models. Without it each CI machine made up its own key, and Android
        // refused the update. A debug key only, public on purpose: published builds will be signed with a private
        // key (F-Droid signs with its own).
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // F-Droid: no encrypted dependency report signed by Google in the APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":speech"))
    implementation(project(":llm"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
}
