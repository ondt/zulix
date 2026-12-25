import com.android.build.api.variant.HostTestBuilder
import groovy.json.JsonSlurper
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "dev.ondt.zulix"
    compileSdk {
        val (major, minor) = libs.versions.compile.sdk.get().split(".").map { it.toInt() }
        version = release(major) { minorApiLevel = minor }
    }
    buildToolsVersion = libs.versions.build.tools.get()

    defaultConfig {
        applicationId = "dev.ondt.zulix"
        minSdk = libs.versions.min.sdk.get().toInt()
        targetSdk = libs.versions.target.sdk.get().toInt()
        versionCode = 314
        versionName = "0.94.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Zulix is in English only, so the libraries' own translations go too: no German date picker or
    // "Navigate up" label in an English app.
    androidResources { localeFilters += "en" }

    signingConfigs {
        // The dev key, committed on purpose so every machine and the Nix build sign the same way, and so a
        // new build always installs over the last one. Never use it for a public release.
        create("dev") {
            storeFile = rootProject.file("keystore/dev.keystore")
            storePassword = "zulix-dev"
            keyAlias = "zulix-dev"
            keyPassword = "zulix-dev"
        }
        // The prod key, named by Gradle properties (zulix.signing.*) or environment variables (ZULIX_SIGNING_*).
        val prodStore = signingSetting("storeFile")
        if (prodStore != null) {
            create("prod") {
                storeFile = file(prodStore)
                storePassword = signingSetting("storePassword")
                keyAlias = signingSetting("keyAlias")
                keyPassword = signingSetting("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("dev")
            // Phones and the emulator.
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            // R8 in full mode: shrinks, optimizes and obfuscates code and resources, with Android's default
            // rules. Zulix's own rules are in src/main/keepRules.
            optimization { enable = true }
            // 64-bit ARM phones only. -Pzulix.abi=x86_64 builds one for the emulator, for checks on this machine.
            ndk { abiFilters += providers.gradleProperty("zulix.abi").orNull?.split(",") ?: listOf("arm64-v8a") }
            // -Pzulix.unsigned=true leaves the APK unsigned, for signing in a separate step.
            signingConfig = when {
                providers.gradleProperty("zulix.unsigned").orNull == "true" -> null
                else -> signingConfigs.findByName("prod") ?: signingConfigs.getByName("dev")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Media3's MP4 reader runs in unit tests (Mp4ExtractorTest), and on the way it calls Android's
    // TextUtils and Log, which are left out off a phone. They answer with empty values instead.
    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin { jvmToolchain(21) }

// The profiles live in src/main/generated/baselineProfiles, made by :baselineprofile on an emulator and
// committed, so the sandboxed build stays offline and reproducible.
baselineProfile {
    mergeIntoMain = true
    automaticGenerationDuringBuild = false
}

/**
 * The app's assets/licenses: everything in licenses/, which stays the one place for them, Zulix's
 * own NOTICE from the repository's root as Zulix-NOTICE.txt, Zulix's own documents there as HTML
 * (THIRDPARTY.md.html and libraries.md.html, made by the root project), and
 * google-play-services-notices.txt, the open source notices Google Play services' libraries carry
 * in their AARs (third_party_licenses.json and .txt), which the app would otherwise leave out.
 * A notice in several AARs is kept once, its longest version, and notices with the same text are
 * written once under all their names.
 */
abstract class LicenseAssets : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val licenses: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val notice: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val aars: ConfigurableFileCollection

    /** Zulix's own documents as HTML, from the root project's licenseDocuments. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val documents: ConfigurableFileCollection

    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun write() {
        val folder = output.get().asFile.resolve("licenses")
        folder.deleteRecursively()
        folder.mkdirs()
        licenses.get().asFile.listFiles()!!.filter { it.isFile }.forEach { it.copyTo(folder.resolve(it.name)) }
        notice.get().asFile.copyTo(folder.resolve("Zulix-NOTICE.txt"))
        documents.asFileTree.forEach { it.copyTo(folder.resolve(it.name)) }

        val notices = sortedMapOf<String, String>(String.CASE_INSENSITIVE_ORDER)
        for (aar in aars.files.sorted()) {
            ZipFile(aar).use { zip ->
                val index = zip.getEntry("third_party_licenses.json") ?: return@use
                val text = zip.getInputStream(zip.getEntry("third_party_licenses.txt")).readBytes()

                @Suppress("UNCHECKED_CAST")
                val entries = JsonSlurper().parse(zip.getInputStream(index)) as Map<String, Map<String, Number>>
                for ((name, at) in entries) {
                    val start = at.getValue("start").toInt()
                    val notice = text.copyOfRange(start, start + at.getValue("length").toInt()).decodeToString().trim()
                    if (notice.length > (notices[name]?.length ?: -1)) notices[name] = notice
                }
            }
        }
        val names = notices.entries.groupBy({ it.value }, { it.key })
        // Only the notices: licenses/index.txt says what they are.
        folder.resolve("google-play-services-notices.txt").writeText(
            names.entries.joinToString("\n\n") { (notice, of) -> "${of.joinToString(", ")}:\n\n$notice" } + "\n",
        )
    }
}

androidComponents {
    // The Baseline Profile plugin's nonMinifiedRelease copies release, optimization block and all, and only
    // turns off the old isMinifyEnabled. Its profiles must name the real classes, not R8's short names.
    finalizeDsl { android -> android.buildTypes.findByName("nonMinifiedRelease")?.optimization?.enable = false }
    // The plugin's build types never ship. They trust the local test server's certificate, so the
    // generator, and checks of the release app, can log in to it (nix/test-server/test-server.sh).
    // Debug trusts it too, through its own network security config; release never does.
    onVariants { variant ->
        if (variant.buildType in setOf("nonMinifiedRelease", "benchmarkRelease")) {
            variant.sources.manifests.addStaticManifestFile("src/testServer/AndroidManifest.xml")
        }
        if (variant.buildType in setOf("debug", "nonMinifiedRelease", "benchmarkRelease")) {
            variant.sources.res?.addStaticSourceDirectory("src/testServer/res")
        }
    }
    // Release unit tests would repeat the debug ones.
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = false
    }
    onVariants { variant ->
        val task = tasks.register<LicenseAssets>("${variant.name}LicenseAssets") {
            licenses.set(rootProject.layout.projectDirectory.dir("licenses"))
            notice.set(rootProject.layout.projectDirectory.file("NOTICE"))
            documents.from(rootProject.tasks.named("licenseDocuments"))
            aars.from(
                variant.runtimeConfiguration.incoming.artifactView {
                    lenient(true)
                    attributes { attribute(Attribute.of("artifactType", String::class.java), "aar") }
                }.files,
            )
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, LicenseAssets::output)
    }
}

// Hilt 2.61 ships a reader that stops at Kotlin 2.4. Remove once Hilt supports 2.5.
configurations.matching { it.name.startsWith("hiltAnnotationProcessor") }.configureEach {
    resolutionStrategy.force(libs.kotlin.metadata.jvm.get().toString())
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    debugImplementation(libs.compose.ui.test.manifest)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.work.runtime)
    // Hands the Baseline Profile to Android at the first start: APKs installed outside Play only get it this way.
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.viewmodel.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.reorderable)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.network.okhttp)
    // Plays videos and audio, and takes videos' first frames, reading through the app's OkHttp client.
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui.compose)
    implementation(libs.media3.inspector)
    implementation(libs.media3.inspector.frame)

    implementation(libs.firebase.messaging)
    // Both need JNA's Android build. Left alone they'd also pull in its desktop one.
    implementation(libs.lazysodium.android) {
        artifact { type = "aar" }
        isTransitive = false
    }
    implementation(libs.jna) { artifact { type = "aar" } }

    testImplementation(testFixtures(project(":core")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)

    androidTestImplementation(testFixtures(project(":core")))
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.uiautomator)
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.ktor.client.mock)
    androidTestImplementation(libs.mockwebserver)
}

fun signingSetting(name: String): String? = providers.gradleProperty("zulix.signing.$name")
    .orElse(providers.environmentVariable("ZULIX_SIGNING_" + name.replace(Regex("([A-Z])"), "_$1").uppercase()))
    .orNull
