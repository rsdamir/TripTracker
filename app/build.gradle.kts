import java.time.Duration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.compose)
}

ksp {
    // Exported Room schemas are checked in so migrations can be tested
    // against the exact schema of every released version.
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "com.peaks.tracker"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.peaks.tracker"
        minSdk = 26
        targetSdk = 36
        // arm64 only — MapLibre's native .so dominates APK size (67MB for 4 ABIs).
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        // 2.14.1 was last published; this build is the offline-map fix release.
        versionCode = 61
        versionName = "2.17.0"

        // Community trails API (Wikiloc-style). Override via env / local.properties / -PPEAKS_API_BASE_URL=
        val peaksApiFromEnv = System.getenv("PEAKS_API_BASE_URL")?.trim().orEmpty()
        val peaksApiFromProp = (project.findProperty("PEAKS_API_BASE_URL") as String?)?.trim().orEmpty()
        val peaksApiFromLocal = run {
            val f = rootProject.file("local.properties")
            if (!f.exists()) return@run ""
            f.readLines()
                .map { it.trim() }
                .firstOrNull { it.startsWith("PEAKS_API_BASE_URL=") }
                ?.substringAfter("=")
                ?.trim()
                ?.trim('"')
                .orEmpty()
        }
        // Dedicated community host (Caddy + Let's Encrypt).
        // Override via env / local.properties for local testing.
        val peaksApi = listOf(peaksApiFromEnv, peaksApiFromProp, peaksApiFromLocal)
            .firstOrNull { it.isNotEmpty() }
            ?: "https://peaks.doona.online/"
        val peaksApiEsc = peaksApi
            .let { if (it.endsWith("/")) it else "$it/" }
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "PEAKS_API_BASE_URL", "\"$peaksApiEsc\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        // Unit tests exercise pure logic that also logs via android.util.Log
        // (e.g. TrackRecorder); return defaults instead of "not mocked".
        unitTests.isReturnDefaultValues = true
    }

    signingConfigs {
        create("release") {
            // Signing secrets MUST come from env (or debug keystore). Never hardcode release passwords.
            // PEAKS_STORE_FILE, PEAKS_STORE_PASSWORD, PEAKS_KEY_ALIAS, PEAKS_KEY_PASSWORD
            val projectStore = rootProject.file("keystore/peaks-release.jks")
            val envStorePath = System.getenv("PEAKS_STORE_FILE")
            val envPass = System.getenv("PEAKS_STORE_PASSWORD")
            val envAlias = System.getenv("PEAKS_KEY_ALIAS")
            val envKeyPass = System.getenv("PEAKS_KEY_PASSWORD")
            val debugStore = file("${System.getProperty("user.home")}/.android/debug.keystore")

            val envStoreFile = envStorePath?.let { file(it) }?.takeIf { it.exists() }
            val hasReleaseSecrets = !envPass.isNullOrBlank()
            val releaseCandidate = when {
                envStoreFile != null -> envStoreFile
                projectStore.exists() && hasReleaseSecrets -> projectStore
                else -> null
            }

            if (releaseCandidate != null && hasReleaseSecrets) {
                storeFile = releaseCandidate
                storePassword = envPass
                keyAlias = envAlias?.takeIf { it.isNotBlank() } ?: "peaks"
                keyPassword = envKeyPass?.takeIf { it.isNotBlank() } ?: envPass
            } else {
                // Safe fallback: debug keystore only (no release password in tree).
                storeFile = if (debugStore.exists()) debugStore else projectStore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
                logger.warn(
                    "PeaksTracker signing: release secrets not set (PEAKS_STORE_PASSWORD). " +
                        "Using debug keystore. Set env vars for production signing."
                )
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            // Same applicationId so sideloaded builds update the store/prod install.
            signingConfig = signingConfigs.getByName("release")
        }
        release {
            // Opt-in R8 on strong hosts: ./gradlew assembleRelease -PpeaksMinify=true
            val enableMinify = (project.findProperty("peaksMinify") as String?)
                ?.equals("true", ignoreCase = true) == true
            isMinifyEnabled = enableMinify
            isShrinkResources = enableMinify
            signingConfig = signingConfigs.getByName("release")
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.core.ktx)

    implementation(libs.material)

    // osmdroid for OpenStreetMap
    implementation(libs.osmdroid.android)
    // OpenAndroMaps .map offline vector rendering (Mapsforge)
    implementation(libs.osmdroid.mapsforge)

    // MapLibre GL Native — real 3D terrain engine (terrain DEM + tilt/pitch)
    implementation(libs.maplibre.android.sdk)

    // Retrofit for APIs (Overpass + Open-Elevation + Nominatim + OSRM)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp.logging.interceptor)

    // Encrypted JWT storage for community auth
    implementation(libs.androidx.security.crypto)

    // Community trail photos
    implementation(libs.coil.compose)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Lifecycle
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.process)
    // Room components
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.guava)

    // Adivery ads (Iranian ad network) — https://docs.adivery.com/android
    // 4.6.9 is the version whose Banner/configure API this code was written
    // against; evaluate newer Adivery releases separately before bumping.
    implementation(libs.adivery.sdk)

    // CameraX — magnifier, night cam, heart-rate PPG (phase 2 tools)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    // JVM unit tests (Phase 1 baseline — GeoUtils, GpxExporter, pure logic)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)

    // Android instrumented tests (Compose, FGS, DB, GPS flow)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.fragment.testing)
}

// A hung unit test must fail fast with a clear timeout instead of
// burning the whole CI job (observed: ~20 min in the Unit tests step).
tasks.withType<Test>().configureEach {
    timeout.set(Duration.ofMinutes(5))
}
