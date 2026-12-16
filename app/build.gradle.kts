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
        versionCode = 101
        versionName = "0.1.1"
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // Two distributions of the same app and the same applicationId:
    //   github: has the in-app updater (docs/PHASE7B-UPDATE.md); the release workflow publishes this one.
    //   fdroid: no updater code, no REQUEST_INSTALL_PACKAGES permission (F-Droid policy), updates come from the store.
    // Dev workflow: `./gradlew :app:installDebug` installs the github debug build (alias task below); `:app:assembleDebug` builds both.
    flavorDimensions += "dist"
    productFlavors {
        create("github") {
            dimension = "dist"
            // owner/repo of the release source. Empty until the project's public repository exists (-Pandrokern.updateRepo=owner/repo).
            buildConfigField("String", "UPDATE_REPO", "\"${providers.gradleProperty("androkern.updateRepo").getOrElse("")}\"")
        }
        create("fdroid") {
            dimension = "dist"
            buildConfigField("String", "UPDATE_REPO", "\"\"")
        }
    }
    signingConfigs {
        // Release signing comes only from the environment (the release workflow); there is no key in the repository.
        val ks = System.getenv("ANDROKERN_KEYSTORE_PATH")
        if (!ks.isNullOrEmpty()) create("release") {
            storeFile = file(ks)
            storePassword = System.getenv("ANDROKERN_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("ANDROKERN_KEY_ALIAS")
            keyPassword = System.getenv("ANDROKERN_KEY_PASSWORD")
        }
    }
    buildTypes {
        debug { isDebuggable = true }
        release {
            isMinifyEnabled = false
            isDebuggable = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    // proot and the compositor library are staged by scripts/stage-native.sh
    sourceSets["main"].jniLibs.srcDir("../build/native")
    // catalog/ ships inside the APK (assets/catalog/...), staged by the task below.
    sourceSets["main"].assets.srcDir("../build/assets")
    buildFeatures { compose = true; aidl = true; buildConfig = true }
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
    // QR code generation for device-to-device pairing (Apache-2.0, pure Java, no Android dependencies).
    implementation("com.google.zxing:core:3.5.3")
}

val stageCatalog = tasks.register<Sync>("stageCatalog") {
    from("../catalog")
    into("../build/assets/catalog")
}
tasks.named("preBuild") { dependsOn(stageCatalog) }

// Keep `./gradlew :app:installDebug` working now that installs are per flavor: it installs the github debug build.
tasks.register("installDebug") {
    group = "install"
    description = "Installs the github debug variant (alias for installGithubDebug)."
    dependsOn("installGithubDebug")
}

// Flavors split the per-variant tasks; keep the flavor-less names that scripts and docs use, covering every flavor.
tasks.register("testDebugUnitTest") { group = "verification"; dependsOn("testGithubDebugUnitTest", "testFdroidDebugUnitTest") }
tasks.register("lintDebug") { group = "verification"; dependsOn("lintGithubDebug", "lintFdroidDebug") }
tasks.register("assembleDebugAndroidTest") { group = "build"; dependsOn("assembleGithubDebugAndroidTest") }
