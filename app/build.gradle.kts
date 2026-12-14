import java.time.Duration

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

ksp {
    // Exported Room schemas are checked in so migrations can be tested
    // against the exact schema of every released version.
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "com.peaks.tracker"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.peaks.tracker"
        minSdk = 26
        targetSdk = 34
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

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.12"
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

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.02.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("androidx.core:core-ktx:1.12.0")

    implementation("com.google.android.material:material:1.11.0")

    // osmdroid for OpenStreetMap
    implementation("org.osmdroid:osmdroid-android:6.1.18")
    // OpenAndroMaps .map offline vector rendering (Mapsforge)
    implementation("org.osmdroid:osmdroid-mapsforge:6.1.18")

    // MapLibre GL Native — real 3D terrain engine (terrain DEM + tilt/pitch)
    implementation("org.maplibre.gl:android-sdk:11.13.5")

    // Retrofit for APIs (Overpass + Open-Elevation + Nominatim + OSRM)
    implementation("com.squareup.retrofit2:retrofit:2.9.0")
    implementation("com.squareup.retrofit2:converter-gson:2.9.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // Encrypted JWT storage for community auth
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Community trail photos
    implementation("io.coil-kt:coil-compose:2.5.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // Lifecycle
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-process:2.7.0")
    // Room components
    implementation("androidx.room:room-runtime:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    implementation("androidx.room:room-guava:2.6.1")

    // Adivery ads (Iranian ad network) — https://docs.adivery.com/android
    // 4.6.9 keeps API compatible with Banner/configure and avoids kotlin-stdlib 2.1
    // (4.9.0 pulls Kotlin 2.1 metadata that compiler 1.9.23 cannot read).
    implementation("com.adivery:sdk:4.6.9")

    // CameraX — magnifier, night cam, heart-rate PPG (phase 2 tools)
    val cameraX = "1.3.4"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")

    // JVM unit tests (Phase 1 baseline — GeoUtils, GpxExporter, pure logic)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:1.9.23")

    // Android instrumented tests (Compose, FGS, DB, GPS flow)
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.6.8")
    androidTestImplementation("androidx.compose.ui:ui-test-manifest:1.6.8")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    debugImplementation("androidx.fragment:fragment-testing:1.6.2")
}

// A hung unit test must fail fast with a clear timeout instead of
// burning the whole CI job (observed: ~20 min in the Unit tests step).
tasks.withType<Test>().configureEach {
    timeout.set(Duration.ofMinutes(5))
}
