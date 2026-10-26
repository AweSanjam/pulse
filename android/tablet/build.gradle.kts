plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Tablet extension: pulls everything from the paired phone and asks Claude on the laptop. No
// Health Connect, no on-device model.
android {
    namespace = "app.vitals.pulse.tab"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.vitals.pulse.tab"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        // Kept out of the repo: set pulseCompanion in ~/.gradle/gradle.properties.
        buildConfigField("String", "COMPANION_URL", "\"${providers.gradleProperty("pulseCompanion").getOrElse("http://127.0.0.1:8787")}\"")
        versionName = "1.0"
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
}
