// llama.cpp through the NDK: the notes model (Gemma 4 E4B / E2B or Qwen3 1.7B, by the phone's memory). The C++
// sources come from the git submodule third_party/llama.cpp: clone with --recurse-submodules, or run
// `git submodule update --init`.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.ajilis.skyr.llm"
    compileSdk = 36

    defaultConfig {
        minSdk = 31
        // ARMv8.2 phones only (dotprod, fp16): see src/main/cpp/CMakeLists.txt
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
    implementation(libs.kotlinx.coroutines.android)
}
