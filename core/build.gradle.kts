import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.LZMAOutputStream

buildscript {
    repositories { mavenCentral() }
    dependencies { classpath(libs.xz) }
}

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Keep both upstream assets intact. Each is decoded only when requested.
@CacheableTask
abstract class PackDiagram : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val script: RegularFileProperty

    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val font: RegularFileProperty

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun pack() {
        pack(script.get().asFile, "markdown/mermaid.min.js", LZMA2Options(7).apply {
            dictSize = 2 * 1024 * 1024
            setLcLp(4, 0)
            pb = 0
            niceLen = 128
        })
        pack(font.get().asFile, "fonts/meslo_nerd.ttf", LZMA2Options(7).apply { dictSize = 1024 * 1024 })
    }

    private fun pack(source: File, name: String, options: LZMA2Options) {
        val target = assets.file("$name.lzma").get().asFile
        target.parentFile.mkdirs()
        LZMAOutputStream(target.outputStream().buffered(), options, source.length()).use { output ->
            source.inputStream().use { it.copyTo(output) }
        }
    }
}

androidComponents.onVariants { variant ->
    val diagram = tasks.register<PackDiagram>("pack${variant.name.replaceFirstChar { it.uppercase() }}Diagram") {
        font.set(layout.projectDirectory.file("src/main/fonts/meslo_nerd.ttf"))
        script.set(layout.projectDirectory.file("src/main/markdown/mermaid.min.js"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(diagram, PackDiagram::assets)
}

android {
    namespace = "dev.mako.vita.code.core"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        minSdk = 31
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Fixtures release their clocks and test providers. Bound native drawing allocations
            // without paying for a new JVM and Android sandbox for every class.
            all { it.forkEvery = 8 }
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
    implementation(libs.xz)
    api(project(":protocol"))
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.foundation)
    api(libs.compose.animation)
    api(libs.activity.compose)
    api(libs.lifecycle.runtime.compose)
    api(libs.graphics.shapes)
    api(libs.coroutines.android)
    api(libs.coil.compose)
    implementation(libs.coil.okhttp)
    implementation(libs.coil.svg)
    implementation(libs.ratex)
    implementation(libs.lifecycle.process)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.okhttp.mockwebserver)
}
