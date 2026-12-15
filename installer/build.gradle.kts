plugins {
    id("com.android.library")
}

// An Android library (not a plain JVM module) on purpose: the compiler then sees only the Android API surface
// (android.jar, API 33), so a JDK-only API such as ProcessHandle fails the build instead of crashing on a device.
android {
    namespace = "dev.androkern.installer"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig { minSdk = 33 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    testImplementation(kotlin("test-junit"))
}

// Resolve everything against android.jar only (no JDK classes), so non-Android APIs fail to compile.
// Main sources only: unit tests run on the host JVM and may use JDK-only helpers (local HTTP server, ProcessHandle).
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().matching { !it.name.contains("UnitTest", ignoreCase = true) && !it.name.contains("AndroidTest", ignoreCase = true) }.configureEach {
    compilerOptions.freeCompilerArgs.add("-no-jdk")
}
