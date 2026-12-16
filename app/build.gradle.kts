plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.androkern.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "dev.androkern"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        debug { isDebuggable = true }
        release { isMinifyEnabled = false; isDebuggable = false }
    }
    // proot and the compositor library are staged by scripts/stage-native.sh
    sourceSets["main"].jniLibs.srcDir("../build/native")
    // catalog/ ships inside the APK (assets/catalog/...), staged by the task below.
    sourceSets["main"].assets.srcDir("../build/assets")
    buildFeatures { compose = true; aidl = true }
    // proot and the compositor are executed from the native library directory, so they must be extracted.
    packaging { jniLibs { useLegacyPackaging = true } }
    testOptions { unitTests.isReturnDefaultValues = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":installer"))
    implementation(project(":terminal-view"))
    testImplementation(kotlin("test-junit"))
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.0")
    // Shizuku API (MIT) for the optional "Fix it for me" path; see docs/PHASE7-SHIZUKU.md
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}

val stageCatalog = tasks.register<Sync>("stageCatalog") {
    from("../catalog")
    into("../build/assets/catalog")
}
tasks.named("preBuild") { dependsOn(stageCatalog) }
