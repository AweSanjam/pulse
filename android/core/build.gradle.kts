plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// Models, scoring, insights and the phone ⇄ tablet sync protocol, shared by phone, tablet and watch.
android {
    namespace = "app.vitals.pulse.core"
    compileSdk = 36
    defaultConfig { minSdk = 29 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
