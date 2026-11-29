plugins {
    alias(libs.plugins.android.application)
}

// The release tag vX.Y.Z is the only version source: the release workflow will pass it as
// -PdisplayVersion=X.Y.Z and derive versionCode from it. A local build has no tag and uses
// 0.0.0; its versionCode is 1 because Android rejects 0.
val displayVersion = (findProperty("displayVersion") as String?) ?: "0.0.0"

android {
    namespace = "io.github.derusto.gocasa.display"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.derusto.gocasa.display"
        minSdk = 28
        targetSdk = 36
        versionName = displayVersion
        versionCode = 1
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation(libs.junit)
}
