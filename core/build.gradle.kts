plugins {
    `java-test-fixtures`
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(21) }

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.collections.immutable)
    api(libs.ktor.client.core)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.jsoup)
    implementation(libs.re2j)

    // The contract tests of MessageDb, which the app's SQLite one runs too, and a server for both to talk to.
    testFixturesApi(libs.junit)
    testFixturesApi(libs.ktor.client.mock)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

// LicenseTextTest reads the HTML that the root project makes of Zulix's own documents in licenses/,
// and the repository's NOTICE.
tasks.test {
    val documents = rootProject.tasks.named("licenseDocuments")
    inputs.files(documents).withPathSensitivity(PathSensitivity.NAME_ONLY)
    inputs.file(rootProject.layout.projectDirectory.file("NOTICE")).withPathSensitivity(PathSensitivity.NAME_ONLY)
    systemProperty("zulix.licenseDocuments", rootProject.layout.buildDirectory.dir("licenseDocuments").get().asFile.path)
}
