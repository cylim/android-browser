import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
}

// GeckoView ships one AAR per ABI. x86_64 runs on the emulators (locally and in CI); build for a
// phone or tablet with -PgeckoAbi=arm64-v8a.
val geckoAbi = (findProperty("geckoAbi") as String?) ?: "x86_64"
val geckoview = when (geckoAbi) {
    "x86_64" -> libs.geckoview.x64
    "arm64-v8a" -> libs.geckoview.arm64
    else -> error("No GeckoView for the ABI $geckoAbi: use x86_64 or arm64-v8a")
}

// uBlock Origin, built in as the content blocker (ADR 0008): the signed Firefox build from its
// GitHub release, checked against this SHA-256 and put into the APK's assets unchanged. To update,
// change both lines: `sha256sum uBlock0_<version>.firefox.signed.xpi`.
val ublockVersion = "1.78.0"
val ublockSha256 = "47351e2b1a14e7843153a2b8a7dc16d58b9152348abbf81562b631c818d06c2d"

/** Downloads uBlock Origin's release and refuses it unless its hash matches. */
abstract class FetchUblock : DefaultTask() {
    @get:Input abstract val version: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun fetch() {
        val name = "uBlock0_${version.get()}.firefox.signed.xpi"
        val xpi = temporaryDir.resolve(name)
        if (!xpi.exists() || hashOf(xpi) != sha256.get()) {
            URI("https://github.com/gorhill/uBlock/releases/download/${version.get()}/$name").toURL()
                .openStream().use { input -> xpi.outputStream().use { input.copyTo(it) } }
        }
        val got = hashOf(xpi)
        check(got == sha256.get()) { "$name has SHA-256 $got, not ${sha256.get()}" }
        // As published, so Mozilla's signature still covers it: GeckoView installs only signed extensions.
        files.sync {
            from(xpi) { rename { "uBlock0@raymondhill.net.xpi" } }
            into(outputDir.dir("extensions"))
        }
    }

    private fun hashOf(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
}

val fetchUblock = tasks.register<FetchUblock>("fetchUblock") {
    version = ublockVersion
    sha256 = ublockSha256
    outputDir = layout.buildDirectory.dir("generated/ublock")
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchUblock, FetchUblock::outputDir)
    }
}

/**
 * Fails when a library the app ships has no entry in res/raw/open_source.json, which Settings →
 * About → Open-source licenses lists (SPEC, "Browsing features"). Each entry names the Maven
 * groups it covers; a group covers the groups under it.
 */
abstract class CheckLicenses : DefaultTask() {
    @get:Input abstract val groups: SetProperty<String>
    @get:InputFile abstract val list: RegularFileProperty

    @TaskAction
    fun check() {
        @Suppress("UNCHECKED_CAST")
        val entries = groovy.json.JsonSlurper().parse(list.get().asFile) as List<Map<String, Any>>
        val covered = entries.flatMap { it["groups"] as List<String> }
        val missing = groups.get().filter { group -> covered.none { group == it || group.startsWith("$it.") } }
        check(missing.isEmpty()) { "Add these groups to ${list.get().asFile.name}, with their licenses: ${missing.sorted()}" }
    }
}

/** Every Maven group in [root]'s dependency graph. */
fun groupsOf(root: org.gradle.api.artifacts.result.ResolvedComponentResult): Set<String> {
    val seen = mutableSetOf<org.gradle.api.artifacts.result.ResolvedComponentResult>()
    val queue = ArrayDeque(listOf(root))
    while (queue.isNotEmpty()) {
        val component = queue.removeFirst()
        if (!seen.add(component)) continue
        component.dependencies.filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>().forEach { queue += it.selected }
    }
    return seen.filter { it != root }.mapNotNull { it.moduleVersion?.group }.toSet()
}

val checkLicenses = tasks.register<CheckLicenses>("checkLicenses") {
    groups = configurations.named("releaseRuntimeClasspath").flatMap { it.incoming.resolutionResult.rootComponent }.map(::groupsOf)
    list = layout.projectDirectory.file("src/main/res/raw/open_source.json")
}
tasks.matching { it.name == "testDebugUnitTest" }.configureEach { dependsOn(checkLicenses) }
// CookieNoticeListTest reads the bundled uBlock Origin.
tasks.withType<Test>().configureEach { dependsOn(fetchUblock) }

android {
    namespace = "app.jrny.browser"
    // GeckoView's AAR metadata asks for compileSdk 37.2.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.jrny.browser"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        // With -Pcoverage, the unit tests measure the lines they reach, for the report CI keeps
        // (createDebugUnitTestCoverageReport). JaCoCo's agent doesn't fit the configuration cache,
        // so a coverage build turns that off and other builds leave coverage out.
        debug {
            enableUnitTestCoverage = providers.gradleProperty("coverage").isPresent
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // Room writes each database version's schema here, for migrations and their tests.
    sourceSets["androidTest"].assets.directories.add("$projectDir/schemas")

    // Compressed inside the APK, which people download as it is from GitHub Releases: about 100 MB
    // instead of over 200 MB. Android unpacks the libraries when it installs the app.
    packaging {
        jniLibs.useLegacyPackaging = true
    }

    // The device tests run on Android 12 too, so lint's NewApi check reads them as well.
    lint {
        checkTestSources = true
        // Every language has every string, and no string English lacks (SPEC, "Languages").
        error += setOf("MissingTranslation", "ExtraTranslation")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Small enough that BackupFileTest fails if reading a backup ever builds a tree of the file.
    testOptions.unitTests.all {
        it.maxHeapSize = "256m"
        // LanguagesTest reads the translations, so a changed string runs it again.
        it.inputs.dir("src/main/res").withPathSensitivity(PathSensitivity.RELATIVE)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(geckoview) {
        // ADR 0002: GeckoView declares Google's proprietary FIDO library for passkeys. Without it,
        // passkeys go through Android's Credential Manager only, which needs no Google library.
        exclude(group = "com.google.android.gms", module = "play-services-fido")
    }
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.guava)
    // Decodes the QR codes the scanner sees (SPEC, "Scan a QR code").
    implementation(libs.zxing.core)
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    // Backup files (SPEC, "Backup").
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    // Google's Accessibility Test Framework runs in AccessibilityChecksTest. Tests only, not in the app.
    androidTestImplementation(libs.compose.ui.test.junit4.accessibility)
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(project(":signin-site"))
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
