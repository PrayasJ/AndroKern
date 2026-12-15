plugins { id("com.android.application") }

android {
    namespace = "dev.androkern.spike"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "dev.androkern.spike.s2"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "s2"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildTypes { debug { isDebuggable = true } }
    packaging { jniLibs { useLegacyPackaging = true } }
    androidResources { noCompress += listOf("bin") }
    sourceSets["main"].jniLibs.srcDir("../../../build/jniLibs")
    sourceSets["main"].assets.srcDir("../../../build/spike-assets")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
