import java.util.Properties // ADDED

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("com.google.gms.google-services")
}

// ADDED: reads MAPS_API_KEY from local.properties
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun telemetryDeadline(property: String): Long {
    // Provisional integration-test default; override after device measurements.
    val configured = providers.gradleProperty(property).orNull ?: return 3_000L
    return configured.toLongOrNull()?.takeIf { it > 0 }
        ?: error("$property must be a positive interval in milliseconds")
}

android {
    namespace = "com.example.motosync"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.motosync"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // ADDED: passes the key into the manifest
        manifestPlaceholders["MAPS_API_KEY"] = localProps.getProperty("MAPS_API_KEY", "")
        buildConfigField("long", "MOTOSYNC_FUEL_FRESHNESS_MS", telemetryDeadline("motosyncFuelFreshnessMs").toString() + "L")
        buildConfigField("long", "MOTOSYNC_BATTERY_FRESHNESS_MS", telemetryDeadline("motosyncBatteryFreshnessMs").toString() + "L")
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    // ADDED: Google Maps for Jetpack Compose
    implementation("com.google.maps.android:maps-compose:6.12.0")
    implementation("androidx.compose.material:material-icons-extended")

    // ADDED: Firebase Firestore for live group ride syncing
    implementation(platform("com.google.firebase:firebase-bom:33.8.0"))
    implementation("com.google.firebase:firebase-firestore")

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}