plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val cocomicAbi = providers.gradleProperty("cocomicAbi").orNull
require(cocomicAbi == null || cocomicAbi in setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")) {
    "cocomicAbi must name one of the supported Android ABIs."
}

android {
    namespace = "com.kaius.cocomic"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.kaius.cocomic"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "0.4.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        if (cocomicAbi != null) ndk.abiFilters.add(cocomicAbi)
    }

    packaging {
        // Let Android extract the JNI libraries when users install the standalone APK.
        jniLibs.useLegacyPackaging = true
        resources.excludes.add("META-INF/INDEX.LIST")
        resources.excludes.add("META-INF/versions/**/OSGI-INF/MANIFEST.MF")
        resources.merges.add("META-INF/io.netty.versions.properties")
        resources.merges.add("META-INF/LICENSE.md")
    }
    sourceSets.getByName("main").assets.srcDir(rootProject.file("web-mic"))

    signingConfigs.getByName("debug") {
        enableV1Signing = true
        enableV2Signing = true
        enableV3Signing = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.11" }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation(platform("androidx.compose:compose-bom:2024.04.00"))
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.getstream:stream-webrtc-android:1.3.10")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("io.netty:netty-codec-http:4.1.141.Final")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.85")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.04.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:rules:1.5.0")
}
