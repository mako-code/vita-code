plugins { alias(libs.plugins.android.test) }

android {
    namespace = "dev.mako.vita.code.benchmark"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        minSdk = 31
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes { create("release") { signingConfig = signingConfigs.getByName("debug"); matchingFallbacks += "release" } }
}

androidComponents { beforeVariants { it.enable = it.buildType == "release" } }

dependencies {
    implementation(libs.benchmark.macro)
    implementation(libs.androidx.test.junit)
    implementation(libs.uiautomator)
}
