plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.mako.vita.code.review"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 31 }
    buildFeatures { compose = true }
    buildTypes { debug { isPseudoLocalesEnabled = true } }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Each window has its own frame clock. Limit worker reuse to bound native drawing memory.
            all { it.forkEvery = 6 }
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
    implementation(project(":core"))
    implementation(project(":feature:composer"))
    implementation(libs.coil.okhttp)
    implementation(libs.zip4j)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
}
