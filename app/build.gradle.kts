import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/*
 * sherpa-onnx (Apache-2.0), with onnxruntime (MIT) inside: it runs TitaNet, the model that tells voices apart. Its
 * release AAR is fetched once from GitHub and checked against its SHA-256: 50 MB with every processor's libraries, too
 * big for the repository. Only the 64-bit ARM libraries go into the app.
 */
val sherpaVersion = "1.13.8"
val sherpaSha256 = "633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96"
val sherpaAar = layout.buildDirectory.file("sherpa/sherpa-onnx-$sherpaVersion.aar")

fun sha256Of(file: File): String = MessageDigest.getInstance("SHA-256").let { md ->
    file.inputStream().use { input ->
        val buf = ByteArray(1 shl 16)
        while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    }
    md.digest().joinToString("") { "%02x".format(it) }
}

val fetchSherpaOnnx = tasks.register("fetchSherpaOnnx") {
    val out = sherpaAar
    val version = sherpaVersion
    val expected = sherpaSha256
    outputs.file(out)
    doLast {
        val file = out.get().asFile
        if (file.exists() && sha256Of(file) == expected) return@doLast
        file.parentFile.mkdirs()
        val part = File(file.parentFile, "${file.name}.part")
        URI("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$version/sherpa-onnx-$version.aar").toURL()
            .openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
        val got = sha256Of(part)
        check(got == expected) { "sherpa-onnx $version: SHA-256 $got, expected $expected" }
        file.delete()
        check(part.renameTo(file)) { "could not keep ${file.name}" }
    }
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
        versionName = if (run != null) "0.6.$run" else "0.6-dev"
        // the speech and notes libraries are built for 64-bit ARM only; sherpa-onnx's AAR brings every processor's
        ndk { abiFilters += "arm64-v8a" }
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

    packaging {
        jniLibs {
            // sherpa-onnx's C and C++ APIs: Skyr uses its JNI library, which needs only onnxruntime
            excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
        }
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
    implementation(files(sherpaAar).builtBy(fetchSherpaOnnx))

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
