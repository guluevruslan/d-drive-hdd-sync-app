plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Ключа в репозитории нет: release подписывается только если CI передал KEYSTORE_FILE.
val releaseKeystorePath = providers.environmentVariable("KEYSTORE_FILE").orNull
    ?.takeIf { it.isNotBlank() }
val releaseStorePassword = providers.environmentVariable("KEYSTORE_PASSWORD").orNull ?: ""

android {
    namespace = "photosync.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "io.github.guluevruslan.photosync"
        minSdk = 34
        targetSdk = 36
        versionCode = providers.environmentVariable("VERSION_CODE").orNull?.trim()?.toIntOrNull() ?: 1
        versionName = "0.1"
    }

    signingConfigs {
        val path = releaseKeystorePath
        if (path != null) {
            create("release") {
                storeFile = rootProject.file(path)
                storePassword = releaseStorePassword
                keyPassword = releaseStorePassword
                keyAlias = "photosync"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = releaseKeystorePath?.let { signingConfigs.getByName("release") }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.room:room-runtime:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("androidx.work:work-runtime:2.12.0")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    // code-scanner тянет старый androidx.fragment, с ним registerForActivityResult ломается (lint InvalidFragmentVersionForActivityResult).
    implementation("androidx.fragment:fragment:1.8.9")

    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.work:work-testing:2.12.0")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
