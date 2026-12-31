plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ayx.translate"
    compileSdk = 34

    defaultConfig {
        applicationId = "ayx.translate"
        minSdk = 24
        targetSdk = 34
        versionCode = 2
        versionName = "1.0.1"

        val rawSig = (System.getenv("SIGNER_SHA256") ?: "").trim().lowercase()
        val maskedSig = if (rawSig.length == 64) {
            rawSig.mapIndexed { i, ch -> ((ch.code xor ((0x4D + i * 19) and 0xFF)) and 0xFF).toString(16).padStart(2, '0') }.joinToString("")
        } else ""
        buildConfigField("String", "SIG_PIN", "\"$maskedSig\"")

        ndk {
            abiFilters += "arm64-v8a"
        }
        resourceConfigurations += listOf(
            "en", "hi", "bn", "ar", "es", "fr", "pt", "ru",
            "id", "tr", "ur", "ta", "te", "zh", "ja", "ko",
        )
    }

    val hasKeystore = System.getenv("KEYSTORE_FILE") != null
    signingConfigs {
        if (hasKeystore) {
            create("release") {
                storeFile = file(System.getenv("KEYSTORE_FILE"))
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasKeystore) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // On-device ultra-fast offline translation + lite unbundled Play Services LanguageID & Image/Video OCR
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.android.gms:play-services-mlkit-language-id:17.0.0")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.2")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition-devanagari:16.0.2")

    // On-device Bengali OCR (tiny 0.82 MB ben.traineddata fetched in CI; arm64-v8a only)
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")

    // On-device neural human voices (sherpa-onnx v1.12.40 static ONNX w/ espeak-ng for Kokoro v1.0 + Coqui BN)
    implementation(files("libs/sherpa-onnx.aar"))
    implementation("org.apache.commons:commons-compress:1.26.2")

    // Periodic background checks for backend app releases & push notifications
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
