// The same speech engines as :speech, built for ARMv8.2 with dotprod and fp16: the instructions that make the
// models' maths several times faster, found on phones from 2018 on (Cortex-A55/A75 and later). Native code only:
// NativeSpeech (in :speech) loads this library where the phone has those instructions.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.ajilis.skyr.speech.armv82"
    compileSdk = 36

    defaultConfig {
        minSdk = 31
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DSKYR_LIB=skyr_speech_armv82", "-DSKYR_ARM_ARCH=armv8.2-a+dotprod+fp16")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("../speech/src/main/cpp/CMakeLists.txt")
        }
    }
}
