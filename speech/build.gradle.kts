// whisper.cpp (Whisper + Parakeet) through the NDK. The C++ sources come from the git submodule third_party/whisper.cpp,
// pinned to the commit Yogurt ships (v1.9.5): clone with --recurse-submodules, or run `git submodule update --init`.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.ajilis.skyr.speech"
    compileSdk = 36

    defaultConfig {
        minSdk = 31
        // phones only: the speech models need a 64-bit ARM processor and its memory; an x86 emulator runs without them
        ndk { abiFilters += "arm64-v8a" }
        consumerProguardFiles("consumer-rules.pro")
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    // libskyr_speech_armv82.so, for the phones that can run it (NativeSpeech)
    implementation(project(":speech-armv82"))
    implementation(libs.kotlinx.coroutines.android)
}
