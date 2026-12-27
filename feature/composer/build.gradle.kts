plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.mako.vita.code.composer"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 31 }
    buildFeatures { compose = true }
    buildTypes { debug { isPseudoLocalesEnabled = true } }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // A stage owns its frame clock. Reuse workers and bound native graphics allocations.
            all { it.forkEvery = 8; it.maxParallelForks = 3 }
        }
    }
    sourceSets["test"].kotlin.directories.add(rootProject.layout.projectDirectory.dir("testing").asFile.path)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

composeCompiler { stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose-stability.conf")) }

dependencies {
    implementation(project(":core"))
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.camera.video)
    implementation(libs.lifecycle.process)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.okhttp.mockwebserver)
}
