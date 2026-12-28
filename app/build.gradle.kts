import com.android.build.api.variant.HostTestBuilder
import groovy.json.JsonSlurper
import java.io.ByteArrayOutputStream
import java.util.zip.ZipFile
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.androidx.baselineprofile)
}

// -Pzulix.fdroid=true builds the version for F-Droid, without Google's libraries: it asks Google Play services for its pushes
// with Zulix's own code. A property and not product flavors, which would rename every task and take a flavor's name
// into the paths of all outputs. What differs is in src/google and src/fdroid.
val isForFdroid = providers.gradleProperty("zulix.fdroid").orNull == "true"
val versionFolder = if (isForFdroid) "src/fdroid" else "src/google"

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
        versionCode = 448
        versionName = "0.166.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Zulix is in English only, so the libraries' own translations go too: no German date picker or
    // "Navigate up" label in an English app.
    androidResources { localeFilters += "en" }
    packaging { resources { excludes += "com/nulabinc/zxcvbn/messages_*.properties" } }

    signingConfigs {
        // The dev key, committed on purpose so every machine and the Nix build sign the same way, and so a
        // new build always installs over the last one. Never use it for a public release.
        create("dev") {
            storeFile = rootProject.file("keystore/dev.keystore")
            storePassword = "zulix-dev"
            keyAlias = "zulix-dev"
            keyPassword = "zulix-dev"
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
            // AGP would add a file with the git commit, but only where there's a .git, and the same source has to give
            // the same APK everywhere. The app's own assets/commit.txt says the commit (CommitAsset below).
            vcsInfo.include = false
            // 64-bit ARM phones only. -Pzulix.abi=x86_64 builds one for the emulator, for checks on this machine.
            ndk { abiFilters += providers.gradleProperty("zulix.abi").orNull?.split(",") ?: listOf("arm64-v8a") }
            // -Pzulix.unsigned=true leaves the APK unsigned, for signing in a separate step. The prod key
            // never gets here: `nix run .#release-prod` signs the finished APK with it.
            signingConfig = when {
                providers.gradleProperty("zulix.unsigned").orNull == "true" -> null
                else -> signingConfigs.getByName("dev")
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

android.sourceSets.named("main") { kotlin.directories += "$versionFolder/kotlin" }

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

    /** Files that take the place of those with the same name in [licenses]. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val replacements: ConfigurableFileCollection

    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun write() {
        val folder = output.get().asFile.resolve("licenses")
        folder.deleteRecursively()
        folder.mkdirs()
        licenses.get().asFile.listFiles()!!.filter { it.isFile }.forEach { it.copyTo(folder.resolve(it.name)) }
        replacements.forEach { it.copyTo(folder.resolve(it.name), overwrite = true) }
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
        if (names.isEmpty()) {
            // Without those libraries the screen has no line for them.
            val index = folder.resolve("index.txt")
            index.writeText(index.readLines().filterNot { "| $PLAY_SERVICES_NOTICES |" in it }.joinToString("\n", postfix = "\n"))
            return
        }
        // Only the notices: licenses/index.txt says what they are.
        folder.resolve(PLAY_SERVICES_NOTICES).writeText(
            names.entries.joinToString("\n\n") { (notice, of) -> "${of.joinToString(", ")}:\n\n$notice" } + "\n",
        )
    }

    private companion object {
        const val PLAY_SERVICES_NOTICES = "google-play-services-notices.txt"
    }
}

/**
 * The commit that's checked out, with "-dirty" at the end if anything differs from it, as Nix writes it. No value
 * without git, or where the source only lies inside another project's checkout.
 */
abstract class CheckedOutCommit : ValueSource<String, CheckedOutCommit.Parameters> {
    interface Parameters : ValueSourceParameters {
        val root: DirectoryProperty
        val ignoresChanges: Property<Boolean>
    }

    @get:Inject abstract val processes: ExecOperations

    override fun obtain(): String? {
        val root = parameters.root.get().asFile.canonicalFile
        val top = git(root, "rev-parse", "--show-toplevel") ?: return null
        if (File(top).canonicalFile != root) return null
        val commit = git(root, "rev-parse", "HEAD") ?: return null
        val isDirty = !parameters.ignoresChanges.get() && git(root, "status", "--porcelain") != ""
        return if (isDirty) "$commit-dirty" else commit
    }

    /** What git prints, or null if it fails or isn't there. */
    private fun git(root: File, vararg command: String): String? = try {
        val output = ByteArrayOutputStream()
        val result = processes.exec {
            // Without optional locks, or it could get in the way of another git command.
            commandLine("git", "--no-optional-locks", *command)
            workingDir = root
            standardOutput = output
            errorOutput = ByteArrayOutputStream()
            isIgnoreExitValue = true
        }
        if (result.exitValue == 0) output.toString().trim() else null
    } catch (_: Exception) {
        null
    }
}

/**
 * The app's assets/commit.txt: the short commit it's built from (BuildCommit.kt). An asset, because a new commit then
 * neither compiles code again nor changes what R8 makes of it.
 */
abstract class CommitAsset : DefaultTask() {
    @get:Input
    @get:Optional
    abstract val commit: Property<String>

    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun write() {
        // Always 7 digits. Git's own short form depends on how many objects a clone has, and the same commit has to
        // give the same APK everywhere.
        val short = commit.orNull.orEmpty().replace(Regex("^([0-9a-f]{7})[0-9a-f]*"), "$1")
        output.get().asFile.resolve("commit.txt").writeText(short)
    }
}

// The Nix package builds without git and passes the commit it knows from the flake. The value is only read while the
// task runs, so a new commit keeps the configuration cache.
val builtCommit = providers.gradleProperty("zulix.commit").orElse(
    providers.of(CheckedOutCommit::class) {
        parameters {
            root = rootProject.layout.projectDirectory
            // F-Droid takes the signing keys out of this file before it builds, and that change shouldn't count.
            ignoresChanges = isForFdroid
        }
    },
)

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
    onVariants { variant ->
        variant.sources.manifests.addStaticManifestFile("$versionFolder/AndroidManifest.xml")
        if (isForFdroid) variant.sources.res?.addStaticSourceDirectory("$versionFolder/res")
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
            if (isForFdroid) replacements.from("$versionFolder/licenses/libraries.md")
            aars.from(
                variant.runtimeConfiguration.incoming.artifactView {
                    lenient(true)
                    attributes { attribute(Attribute.of("artifactType", String::class.java), "aar") }
                }.files,
            )
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, LicenseAssets::output)
        val commitTask = tasks.register<CommitAsset>("${variant.name}CommitAsset") { commit = builtCommit }
        variant.sources.assets?.addGeneratedSourceDirectory(commitTask, CommitAsset::output)
    }
}

// Hilt 2.61 ships a reader that stops at Kotlin 2.4. Remove once Hilt supports 2.5.
configurations.matching { it.name.startsWith("hiltAnnotationProcessor") }.configureEach {
    resolutionStrategy.force(libs.kotlin.metadata.jvm.get().toString())
}

// Google's push library and what comes with it, partly closed source: only in the version that isn't for F-Droid.
val googleImplementation = configurations.dependencyScope("googleImplementation")
if (!isForFdroid) configurations.implementation { extendsFrom(googleImplementation.get()) }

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
    implementation(libs.ktor.client.okhttp)
    implementation(libs.reorderable)
    implementation(libs.zxcvbn)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.network.okhttp)
    // Plays videos and audio, and takes videos' first frames, reading through the app's OkHttp client.
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui.compose)
    implementation(libs.media3.inspector)
    implementation(libs.media3.inspector.frame)

    "googleImplementation"(libs.firebase.messaging)
    "googleImplementation"(libs.kotlinx.coroutines.play.services)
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
