import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing is loaded from a gitignored signing.properties at the repo root (see
// that file). It points at the stable release keystore — the SAME key every public APK
// is signed with, so updates install in place. If the file is absent (e.g. a contributor
// just building locally), the release build falls back to the debug keystore.
val signingProps = Properties()
rootProject.file("signing.properties").let { f ->
    if (f.exists()) f.inputStream().use { signingProps.load(it) }
}
val releaseStoreFile = signingProps.getProperty("storeFile")?.let { path ->
    val f = File(path)
    if (f.isAbsolute) f else rootProject.file(path)
}
val hasReleaseSigning = releaseStoreFile?.exists() == true

android {
    namespace = "io.github.saltmango.navbeam"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    ndkVersion = "27.1.12297006"
    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = "4.1.2"
    }
    packaging.jniLibs.excludes += "**/libmaplibre.so"

    defaultConfig {
        externalNativeBuild.cmake {
            targets += "maplibre"
            arguments += listOf("-DANDROID_STL=c++_static", "-DCMAKE_CXX_FLAGS_DEBUG=-O1 -g0",
                "-DCMAKE_C_FLAGS_DEBUG=-O1 -g0")
            providers.environmentVariable("NAVBEAM_MAPLIBRE_SOURCE").orNull?.let {
                arguments += "-DNAVBEAM_MAPLIBRE_SOURCE=$it"
            }
        }
        applicationId = "io.github.saltmango.navbeam"
        // API 29 (Android 10) is the real floor: the dash link is built on WifiNetworkSpecifier
        // + ConnectivityManager.requestNetwork(specifier), both added in API 29, and that IS the
        // app. Below 29 the core feature can't run and the unguarded calls would crash, so we
        // don't pretend to support it. Also makes the API-26 notification paths always safe.
        minSdk = 29
        targetSdk = 36
        // Default version baseline for local builds; release tags override versionName via -PversionName.
        // Bump versionCode ahead of the last tagged release (v1.1.0 = 16) so future updates install in place.
        versionCode = project.findProperty("versionCode")?.toString()?.toIntOrNull() ?: 17
        versionName = project.findProperty("versionName")?.toString() ?: "1.1.0"

        // Ship arm64-v8a only: every modern OEM phone (OnePlus/Samsung/Xiaomi/Nothing…) is
        // 64-bit ARM. Exclude unused ABI variants of all native libraries.
        ndk { abiFilters += "arm64-v8a" }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning && releaseStoreFile != null) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "src/main/keepRules/rules.keep",
            )
            // Release builds must use the real release keystore (from signing.properties) so
            // updates share one signature. Never silently fall back to the public debug keystore
            // unless explicitly requested via -PallowDebugReleaseSigning=true.
            signingConfig = when {
                hasReleaseSigning -> signingConfigs.getByName("release")
                project.findProperty("allowDebugReleaseSigning")?.toString()?.toBoolean() == true ->
                    signingConfigs.getByName("debug")
                else -> null
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.ui.text.google.fonts)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.maps.compose)
    implementation(libs.play.services.maps)
    implementation(libs.play.services.location)
    implementation(libs.places)
    implementation(libs.brouter.core)
    implementation(libs.brouter.mapaccess)
    implementation(libs.maplibre)
    implementation(libs.protobuf.java)
    implementation(libs.conscrypt.android)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
