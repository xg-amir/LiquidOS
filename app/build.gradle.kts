plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.liquidos.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.liquidos.launcher"
        minSdk = 28
        targetSdk = 35
        versionCode = 10
        versionName = "0.9.1"
    }

    buildFeatures { viewBinding = false }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}


dependencies {
    // Official Shizuku / Sui API and provider (MIT). Permission is still user-approved at runtime.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
