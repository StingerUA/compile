plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.stingerua.rttranslator"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.stingerua.rttranslator"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        // Только процессоры телефонов: APK почти вдвое меньше.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Постоянный отладочный ключ: новая сборка из GitHub Actions
    // устанавливается поверх старой без удаления приложения.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    flavorDimensions += "side"
    productFlavors {
        create("russian") {
            dimension = "side"
            applicationIdSuffix = ".ru"
            buildConfigField("boolean", "IS_RUSSIAN", "true")
        }
        create("turkish") {
            dimension = "side"
            applicationIdSuffix = ".tr"
            buildConfigField("boolean", "IS_RUSSIAN", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions { unitTests { isIncludeAndroidResources = true } }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation("com.google.mlkit:translate:17.0.3")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.10.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

