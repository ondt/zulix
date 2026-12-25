import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer

buildscript {
    repositories { mavenCentral() }
    // For the build only, never in the app: turns Zulix's own documents in licenses/ into HTML.
    dependencies {
        classpath("org.commonmark:commonmark:0.27.0")
        classpath("org.commonmark:commonmark-ext-gfm-tables:0.27.0")
        classpath("org.commonmark:commonmark-ext-autolink:0.27.0")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}

/**
 * Zulix's own documents in licenses/, written in Markdown, as HTML of the kind the Zulip server
 * sends for messages (paragraphs, headings, lists, tables, code), so the app's licenses screen draws
 * them as it draws messages. The license texts themselves aren't touched: the app shows them as written.
 */
abstract class LicenseDocuments : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val documents: ConfigurableFileCollection

    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun write() {
        val extensions = listOf(TablesExtension.create(), AutolinkExtension.create())
        val parser = Parser.builder().extensions(extensions).build()
        // A line break inside a paragraph is a space, as Markdown means it: the message renderer keeps newlines.
        val renderer = HtmlRenderer.builder().extensions(extensions).softbreak(" ").build()
        val folder = output.get().asFile
        folder.deleteRecursively()
        folder.mkdirs()
        for (document in documents.files) {
            folder.resolve("${document.name}.html").writeText(renderer.render(parser.parse(document.readText())))
        }
    }
}

// The same two files as core's licenses/LicenseText.kt names.
tasks.register<LicenseDocuments>("licenseDocuments") {
    val isForFdroid = providers.gradleProperty("zulix.fdroid").orNull == "true"
    // The version for F-Droid has fewer libraries (app/build.gradle.kts).
    documents.from("licenses/THIRDPARTY.md", if (isForFdroid) "app/src/fdroid/licenses/libraries.md" else "licenses/libraries.md")
    output.set(layout.buildDirectory.dir("licenseDocuments"))
}
