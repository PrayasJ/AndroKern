plugins {
    id("com.android.application")
}

android {
    namespace = "dev.androkern.spike"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "dev.androkern.spike"
        minSdk = 28
        versionCode = 2
        versionName = "s1-v2"
        ndk { abiFilters += "arm64-v8a" }
    }

    flavorDimensions += "target"
    productFlavors {
        // Same code, two targetSdk values: 28 (data-dir exec still allowed) and 36 (current rules).
        create("t28") { dimension = "target"; targetSdk = 28; applicationIdSuffix = ".t28" }
        create("t36") { dimension = "target"; targetSdk = 36; applicationIdSuffix = ".t36" }
    }

    buildTypes {
        debug { isDebuggable = true }
    }

    packaging {
        jniLibs { useLegacyPackaging = true } // extract lib*.so into nativeLibraryDir
    }

    androidResources { noCompress += listOf("bin") }

    sourceSets["main"].jniLibs.srcDir("../../../build/jniLibs")
    sourceSets["main"].assets.srcDir("../../../build/spike-assets")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
