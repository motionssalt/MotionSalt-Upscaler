plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
val build = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
android {
    namespace = "com.motionsalt.upscaler"
    compileSdk = (System.getenv("MSU_ANDROID_SDK") ?: "37").toInt()
    defaultConfig {
        applicationId = "com.motionsalt.upscaler"
        minSdk = 26
        targetSdk = (System.getenv("MSU_ANDROID_SDK") ?: "37").toInt()
        versionCode = build
        versionName = "1.0.$build"
    }
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }
    signingConfigs {
        if (System.getenv("MSU_STORE_FILE") != null) create("ci") {
            storeFile = file(System.getenv("MSU_STORE_FILE"))
            storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("ANDROID_KEY_ALIAS")
            keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
        }
    }
    buildTypes { release { signingConfig = signingConfigs.findByName("ci"); isMinifyEnabled = false } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
}
dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.08.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.2")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.media3:media3-exoplayer:1.7.1")
    implementation("androidx.media3:media3-ui:1.7.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.7.1")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
}
