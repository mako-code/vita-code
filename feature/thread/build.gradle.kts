plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.mako.vita.code.thread"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 31 }
    buildFeatures { compose = true }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // ThreadStage owns its frame clock. Recycle before native graphics accumulate.
            all { it.forkEvery = 6; it.maxParallelForks = 3 }
        }
    }
    sourceSets["test"].kotlin.directories.add(rootProject.layout.projectDirectory.dir("testing/ui").asFile.path)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

composeCompiler { stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose-stability.conf")) }

dependencies {
    implementation(libs.coil.okhttp)
    implementation(project(":core"))
    implementation(project(":feature:composer"))
    implementation(libs.webkit)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.lifecycle.process)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
}
