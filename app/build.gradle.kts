import java.io.ByteArrayOutputStream
import java.time.Duration

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.mako.vita.code"
    ndkVersion = libs.versions.ndk.get()
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.mako.vita.code"
        minSdk = 31
        targetSdk = 37
        versionCode = 58
        versionName = "0.26.0"
        // Public identifiers of T3's own sign-in service, as their build configuration publishes them.
        buildConfigField("String", "CLERK_FRONTEND_API", "\"https://clerk.t3.codes\"")
        buildConfigField("String", "CLERK_JWT_TEMPLATE", "\"t3-relay\"")
        buildConfigField("String", "RELAY_URL", "\"https://relay.t3.codes\"")
    }

    splits.abi {
        isEnable = true
        reset()
        include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
        isUniversalApk = true
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            // Adds en-XA, English with accents and 40 % more length, to see what a translation will do.
            isPseudoLocalesEnabled = true
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed for sideloading. A store build needs its own key.
            signingConfig = signingConfigs.getByName("debug")
        }
        // As fast as a release, with an id and data of its own, and with src/trial, which can show any pet and the first start again.
        create("trial") {
            initWith(getByName("release"))
            applicationIdSuffix = ".trial"
            matchingFallbacks += "release"
        }
    }

    // Tells Android which languages there are words for, read from the values folders.
    androidResources {
        generateLocaleConfig = true
        // Of the libraries' words only those in a language the app speaks too. The last two are the pseudo languages of debug builds.
        localeFilters += listOf("en", "de", "es", "fr", "ja", "ko", "pl", "pt", "pt-rBR", "ru", "sv", "b+zh+Hans", "zh-rCN", "en-rXA", "ar-rXB")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The stand-in computer, which other modules test with too.
    sourceSets["test"].kotlin.directories.add(rootProject.layout.projectDirectory.dir("testing").asFile.path)
    sourceSets["test"].kotlin.directories.add(layout.projectDirectory.dir("src/trial/kotlin").asFile.path)
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // TestVitaApp tears down the old graph and installs a fresh window
                // recomposer. Keep batches short to bound retained native graphics.
                it.forkEvery = 4
                // A shared application context keeps the last activity's AutofillClient,
                // including its entire chat, alive in the next test's heap.
                it.systemProperty("robolectric.createActivityContexts", "true")
                // The webhook round trip runs this relay and a local stand-in for Firebase.
                it.inputs.files(rootProject.fileTree("relay/src"), rootProject.file("relay/test/android.js"),
                    rootProject.file("relay/test/fixture.js"), rootProject.file("relay/test/google.js"), rootProject.file("relay/test/address.json"))
                    .withPropertyName("testRelay").withPathSensitivity(PathSensitivity.RELATIVE)
                // Each worker has its own test application and loopback servers.
                it.maxParallelForks = 4
                // This covers the whole task. Local runs include hundreds of isolated
                // application processes. CI sets a shorter budget for each shard.
                it.timeout = Duration.ofMinutes(120)
            }
        }
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

androidComponents {
    onVariants { variant ->
        val release = variant.buildType == "release"
        if (release) {
            variant.packaging.jniLibs.excludes.addAll("lib/x86/**", "lib/x86_64/**")
            // Firebase ships its source schemas alongside the compiled messages. The coroutine
            // debugger also bundles a class for attaching to a JVM. Neither runs in a release APK.
            variant.packaging.resources.excludes.addAll(
                "/client_analytics.proto", "/messaging_event.proto", "/messaging_event_extension.proto", "/DebugProbesKt.bin",
            )
        }
        for (output in variant.outputs) {
            val abi = output.filters.singleOrNull()?.identifier
            if (abi == null) {
                // Keep the existing paths for sideloads and debug installs.
                output.outputFileName.set("app-${variant.name}.apk")
            } else {
                output.enabled.set(release && abi in setOf("arm64-v8a", "armeabi-v7a"))
            }
        }
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose-stability.conf"))
}

dependencies {
    implementation(project(":core"))
    implementation(project(":feature:composer"))
    implementation(project(":feature:connect"))
    implementation(project(":feature:home"))
    implementation(project(":feature:thread"))
    implementation(project(":feature:review"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:live"))
    implementation(libs.lifecycle.process)
    implementation(libs.coil.okhttp)
    implementation(libs.core.ktx)
    implementation(libs.window)
    implementation(libs.glance.appwidget)
    // Glance asks for a 2021 version, whose shrinker rules let the release build crash on start.
    implementation(libs.work.runtime)
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.installations)
    implementation(libs.profileinstaller)
    debugImplementation(libs.compose.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.okhttp.mockwebserver)
}


abstract class ReleaseResources @javax.inject.Inject constructor(private val commands: ExecOperations) {
    private fun run(tool: File, vararg args: String): String {
        val output = ByteArrayOutputStream()
        commands.exec {
            commandLine(tool, *args)
            standardOutput = output
        }
        return output.toString("UTF-8")
    }

    // Shorten only our translated text names. Android looks them up by ID.
    // Keep library, manifest, launcher, widget and drawable names for lookup by name.
    fun compactText(tool: File, sources: FileCollection, table: File, work: File) {
        val translated = Regex("""<(string|plurals)\s+name="([a-zA-Z0-9_]+)"\s*>""")
        val own = sources.flatMap { file ->
            translated.findAll(file.readText()).map { it.groupValues[1] + "/" + it.groupValues[2] }
        }.toSet()
        val symbols = Regex("""(?m)^\s*resource 0x[a-fA-F0-9]+ (\S+)""")
        val names = symbols.findAll(run(tool, "dump", "resources", "--no-values", table.path))
            .map { it.groupValues[1] }.toSet()
        check("string/app_name" in names && names.intersect(own).isNotEmpty()) { "Unexpected release resource table" }
        val rules = work.resolve("resources.cfg")
        rules.writeText((names - own).sorted().joinToString("\n", postfix = "\n") { "$it#no_collapse" })
        val result = work.resolve(table.name)
        run(tool, "optimize", "--collapse-resource-names", "--deduplicate-entry-values",
            "--resources-config-path", rules.path, "-o", result.path, table.path)
        result.copyTo(table, overwrite = true)
    }

    fun compressDiagram(tool: File, archive: File, work: File) {
        val result = work.resolve(archive.name)
        run(tool, "-f", "-z", "4", archive.path, result.path)
        if (result.length() < archive.length()) result.copyTo(archive, overwrite = true)
    }
}

val releaseResources = objects.newInstance<ReleaseResources>()
val releaseAapt = androidComponents.sdkComponents.aapt2.flatMap { it.executable }
val localStrings = rootProject.fileTree(rootDir) {
    include("app/src/main/res/values/*.xml", "core/src/main/res/values/*.xml", "feature/*/src/main/res/values/*.xml")
}
// Do this within AGP's resource task before packaging. Gradle caches the result and signs the assembled APK as usual.
tasks.matching { it.name == "optimizeReleaseResources" }.configureEach {
    inputs.files(localStrings).withPathSensitivity(PathSensitivity.RELATIVE)
    val tool = releaseAapt
    val definitions = localStrings
    val optimizer = releaseResources
    doLast {
        val packages = outputs.files.asFileTree.matching { include("**/*.ap_") }
        check(!packages.isEmpty) { "Missing release resource packages" }
        packages.forEach { optimizer.compactText(tool.get().asFile, definitions, it, temporaryDir) }
    }
}

// Run Zopfli once on the large Mermaid script, before AGP shares it across signed APKs.
// Both the packaged script and its file name stay identical to the vendored asset.
val aligner = if (System.getProperty("os.name").startsWith("Windows")) "zipalign.exe" else "zipalign"
val alignerPath = "build-tools/${android.buildToolsVersion}/$aligner"
val releaseZipalign = androidComponents.sdkComponents.sdkDirectory.map { it.file(alignerPath) }
tasks.matching { it.name == "compressReleaseAssets" }.configureEach {
    val tool = releaseZipalign
    val optimizer = releaseResources
    inputs.file(tool).withPathSensitivity(PathSensitivity.NONE)
    doLast {
        val diagram = outputs.files.asFileTree.matching { include("**/markdown/mermaid.min.js.jar") }.singleFile
        optimizer.compressDiagram(tool.get().asFile, diagram, temporaryDir)
    }
}
