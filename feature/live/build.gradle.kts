plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.mako.vita.code.live"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = libs.versions.ndk.get()
    defaultConfig {
        minSdk = 31
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64") }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            val terminal = providers.environmentVariable("VITA_TERMINAL_LIB").orNull
            val loopback = providers.environmentVariable("VITA_LOOPBACK_LIB").orNull
            all { test ->
                // The JVM cannot load one JNI library in both a plain test and a Robolectric class loader.
                test.forkEvery = if (terminal == null) 6 else 1
                if (terminal != null) test.inputs.file(terminal)
                if (loopback != null) test.inputs.file(loopback)
            }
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
    implementation(libs.webkit)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.okhttp.mockwebserver)
}
