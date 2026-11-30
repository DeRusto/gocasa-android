plugins {
    alias(libs.plugins.android.application)
}

// The release tag vX.Y.Z is the only version source: the release workflow passes it as
// -PdisplayVersion=X.Y.Z. A local build has no tag and uses 0.0.0.
val displayVersion = (findProperty("displayVersion") as String?) ?: "0.0.0"
val (versionMajor, versionMinor, versionPatch) =
    Regex("""(\d+)\.(\d+)\.(\d+)""").matchEntire(displayVersion)?.destructured?.toList()?.map(String::toLong)
        ?: error("displayVersion must be X.Y.Z, got '$displayVersion'")

// versionCode = X*10000 + Y*100 + Z. Y and Z must stay below 100 so codes never collide, and the
// code must fit Android's limit of 2100000000. Android rejects 0, so the local 0.0.0 build gets 1.
val displayVersionCode = run {
    require(versionMinor < 100 && versionPatch < 100) {
        "displayVersion minor and patch must be below 100, got '$displayVersion'"
    }
    val code = versionMajor * 10000 + versionMinor * 100 + versionPatch
    require(code <= 2_100_000_000L) { "displayVersion '$displayVersion' is too large for a versionCode" }
    code.coerceAtLeast(1L).toInt()
}

android {
    namespace = "io.github.derusto.gocasa.display"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.derusto.gocasa.display"
        minSdk = 28
        targetSdk = 36
        versionName = displayVersion
        versionCode = displayVersionCode
        // The update check. -PreleasesApi=<url> points a test build at a stand-in for GitHub.
        val releasesApi = (findProperty("releasesApi") as String?)
            ?: "https://api.github.com/repos/DeRusto/gocasa-android/releases/latest"
        buildConfigField("String", "RELEASES_API", "\"$releasesApi\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.all {
            // Lets the version test know which version, if any, this build was given.
            it.systemProperty("displayVersion.requested", findProperty("displayVersion") ?: "")
            // The Camera wake test vectors both builds' tests share.
            val cameraWakeVectors = rootProject.file("../test-vectors/camera-wake.json")
            it.inputs.file(cameraWakeVectors)
            it.systemProperty("cameraWakeVectors", cameraWakeVectors.absolutePath)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.core)
    implementation(libs.androidx.webkit)
    testImplementation(libs.junit)
    // A real org.json: the one in android.jar is a stub in unit tests.
    testImplementation(libs.json)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.junit)
}
