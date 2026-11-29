plugins {
    alias(libs.plugins.android.application)
}

// The release tag vX.Y.Z is the only version source: the release workflow passes it as
// -PdisplayVersion=X.Y.Z. A local build has no tag and uses 0.0.0.
val displayVersion = (findProperty("displayVersion") as String?) ?: "0.0.0"
val (versionMajor, versionMinor, versionPatch) =
    Regex("""(\d+)\.(\d+)\.(\d+)""").matchEntire(displayVersion)?.destructured?.toList()?.map(String::toInt)
        ?: error("displayVersion must be X.Y.Z, got '$displayVersion'")

// versionCode = X*10000 + Y*100 + Z; Android rejects 0, so the local 0.0.0 build gets 1.
val displayVersionCode = (versionMajor * 10000 + versionMinor * 100 + versionPatch).coerceAtLeast(1)

android {
    namespace = "io.github.derusto.gocasa.display"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.derusto.gocasa.display"
        minSdk = 28
        targetSdk = 36
        versionName = displayVersion
        versionCode = displayVersionCode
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
