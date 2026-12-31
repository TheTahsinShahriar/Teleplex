plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.teleplex.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.teleplex.app"
        minSdk = 23
        targetSdk = 35
        // The release workflow passes the version from the git tag.
        versionCode = (project.findProperty("versionCode") ?: 2).toString().toInt()
        versionName = (project.findProperty("versionName") ?: "1.1.0").toString()

        // The bundled TDLib is ARM only. Without this, x86 code from other libraries makes
        // x86 devices skip their ARM translation and TDLib is never found.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        // Released builds carry no Telegram keys: each person enters their own the first time.
        buildConfigField("int", "TELEGRAM_API_ID", "0")
        buildConfigField("String", "TELEGRAM_API_HASH", "\"\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Set by the release workflow from GitHub Secrets; without them the release APK is unsigned.
    val keystore = System.getenv("KEYSTORE_FILE")
    if (!keystore.isNullOrEmpty()) {
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        debug {
            // Optional shortcut for development; keep the keys in ~/.gradle/gradle.properties.
            buildConfigField("int", "TELEGRAM_API_ID", (project.findProperty("TELEGRAM_API_ID") ?: 0).toString())
            buildConfigField("String", "TELEGRAM_API_HASH", "\"${project.findProperty("TELEGRAM_API_HASH") ?: ""}\"")
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    sourceSets {
        getByName("main") {
            // TDLib, compiled by .github/workflows/tdlib.yml
            jniLibs.srcDir("libs")
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.ui)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.qrcodegen)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(kotlin("test"))
}
