// Vendored from termux-app v0.118.3 (Apache-2.0). See ../README.md.
plugins { id("com.android.library") }

android {
    namespace = "com.termux.terminal"
    compileSdk = 36
    defaultConfig { minSdk = 33 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
