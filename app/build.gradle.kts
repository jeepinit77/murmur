import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.murmur"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.murmur"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // sherpa-onnx ships arm64 + armv7 + x86_64 libs; Pixels are arm64. Keep x86_64 for the emulator.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    // foss: open-source voices only (sherpa-onnx). play: also offers Google's on-device voices
    // and Gemini Nano table summaries through ML Kit, a proprietary library, on phones that support them.
    flavorDimensions += "distribution"
    productFlavors {
        create("play") {
            dimension = "distribution"
            isDefault = true
        }
        create("foss") {
            dimension = "distribution"
        }
    }

    // Release builds are signed only with the release key, never the debug key. Give its details
    // as Gradle properties (~/.gradle/gradle.properties) or environment variables:
    // MURMUR_KEYSTORE_FILE, MURMUR_KEYSTORE_PASSWORD, MURMUR_KEY_ALIAS, MURMUR_KEY_PASSWORD.
    // Without them the release APK is built unsigned (CI builds it only to check that it builds).
    fun secret(name: String): String? =
        (providers.gradleProperty(name).orNull ?: providers.environmentVariable(name).orNull)?.takeIf { it.isNotBlank() }
    val releaseKey = secret("MURMUR_KEYSTORE_FILE")?.let { path ->
        signingConfigs.create("release") {
            storeFile = file(path)
            storePassword = secret("MURMUR_KEYSTORE_PASSWORD")
            keyAlias = secret("MURMUR_KEY_ALIAS")
            keyPassword = secret("MURMUR_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = releaseKey
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/*.md")
        // Extracting native libs keeps the ONNX runtime mmap-friendly and the APK diff small.
        jniLibs.useLegacyPackaging = true
    }
    // Lint errors fail the build.
    lint {
        abortOnError = true
        // Reports every produceState here even though each one assigns value (checked by hand
        // December 2026); the detector doesn't follow assignments inside withContext or loops.
        disable += "ProduceStateDoesNotAssignValue"
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// sherpa-onnx comes either from the prebuilt AAR (scripts/fetch-sherpa-onnx.sh, used by CI) or
// from a source build (scripts/build-sherpa-from-source.sh), which vendors the Kotlin API into
// src/main/java/com/k2fsa and the native libraries into src/main/jniLibs.
val sherpaAar = rootProject.file("app/libs/sherpa-onnx.aar")
val sherpaFromSource = file("src/main/java/com/k2fsa/sherpa/onnx/Tts.kt").exists()
if (!sherpaAar.exists() && !sherpaFromSource) {
    logger.warn("sherpa-onnx missing: run ./scripts/fetch-sherpa-onnx.sh or ./scripts/build-sherpa-from-source.sh")
}

dependencies {
    implementation(project(":core:text"))
    if (!sherpaFromSource) implementation(files(sherpaAar))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.work.runtime)
    implementation(libs.okhttp)
    implementation(libs.pdfbox.android)
    implementation(libs.commons.compress)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.guava)
    debugImplementation(libs.androidx.compose.ui.tooling)
    "playImplementation"(libs.mlkit.genai.tts)
    "playImplementation"(libs.mlkit.genai.prompt)
    "playImplementation"(libs.mlkit.text.recognition)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockito)
    testImplementation(libs.okhttp.mockwebserver)
}
