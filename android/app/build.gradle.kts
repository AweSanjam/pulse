plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.vitals.pulse"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.vitals.pulse"
        minSdk = 29
        targetSdk = 35
        versionCode = 4
        // Kept out of the repo: set pulseCompanion in ~/.gradle/gradle.properties.
        buildConfigField("String", "COMPANION_URL", "\"${providers.gradleProperty("pulseCompanion").getOrElse("http://127.0.0.1:8787")}\"")
        versionName = "1.3"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Sideload build: signed with the local debug key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation(project(":ui"))
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("com.google.mediapipe:tasks-genai:0.10.27")
    // Wear Data Layer: pushes the last 7 scored days to the watch app (same id + key).
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
}
