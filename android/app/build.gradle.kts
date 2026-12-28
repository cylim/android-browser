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
val ublockVersion = "1.78.2"
val ublockSha256 = "8e2ab7a53250b3543318fe5bf98c5017333296b5d24d6070add67142818d10fe"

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

// ADR 0020: the GitHub build downloads and installs Okapi's own new versions, while the person
// has turned that on. -PplayStore makes the Google Play build instead, with neither the
// REQUEST_INSTALL_PACKAGES permission nor the installer's code: src/play holds a stub that says
// there is no installer. Both builds keep the same task names and APK paths.
val playStore = providers.gradleProperty("playStore").isPresent
val updateSources = if (playStore) "play" else "selfupdate"

/**
 * Small APKs for the installer's device tests (ADR 0020): manifests without code, each signed so
 * that one check refuses it, or none does. "newer" and "debuggable" are signed with the debug key
 * this build signs the app with, "rotated" with a throwaway key that the debug key rotated to,
 * and "stranger" with a throwaway key of its own. The throwaway keys are made in this task's
 * own temporary folder at each build, and no key is ever committed.
 */
abstract class MakeUpdateTestApks : DefaultTask() {
    @get:Input abstract val buildTools: Property<String>
    @get:Input abstract val platformJar: Property<String>
    @get:Input abstract val debugKeystore: Property<String>
    @get:Input abstract val debugStorePassword: Property<String>
    @get:Input abstract val debugKeyAlias: Property<String>
    @get:Input abstract val debugKeyPassword: Property<String>
    @get:Input abstract val applicationId: Property<String>
    @get:Input abstract val ownVersionCode: Property<Int>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    private fun run(vararg command: String) {
        exec.exec { commandLine(*command) }
    }

    @TaskAction
    fun make() {
        val tools = buildTools.get()
        val java = File(System.getProperty("java.home"), "bin/java").path
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val apksigner = arrayOf(java, "-jar", "$tools/lib/apksigner.jar")
        val work = temporaryDir.apply { deleteRecursively(); mkdirs() }
        val out = outputDir.get().asFile.resolve("update-test").apply { deleteRecursively(); mkdirs() }
        val throwaway = "throwaway-only-for-this-build"
        fun key(name: String) = work.resolve("$name.p12").also {
            run(keytool, "-genkeypair", "-keystore", it.path, "-storetype", "PKCS12", "-storepass", throwaway, "-keypass", throwaway,
                "-alias", name, "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-dname", "CN=Okapi update test $name")
        }
        val stranger = key("stranger")
        val rotated = key("rotated")
        val debug = arrayOf("--ks", debugKeystore.get(), "--ks-pass", "pass:${debugStorePassword.get()}", "--ks-key-alias", debugKeyAlias.get(), "--key-pass", "pass:${debugKeyPassword.get()}")
        fun other(store: File, alias: String) = arrayOf("--ks", store.path, "--ks-pass", "pass:$throwaway", "--ks-key-alias", alias)
        val lineage = work.resolve("lineage.bin")
        run(*apksigner, "rotate", "--out", lineage.path, "--old-signer", *debug, "--new-signer", *other(rotated, "rotated"))
        val own = ownVersionCode.get()
        val id = applicationId.get()
        data class Apk(val name: String, val pkg: String, val code: Int, val minSdk: Int, val debuggable: Boolean, val signer: Array<String>)
        listOf(
            Apk("newer", id, own + 1, 29, false, debug),
            Apk("same", id, own, 29, false, debug),
            Apk("other-app", "$id.other", own + 1, 29, false, debug),
            Apk("debuggable", id, own + 1, 29, true, debug),
            Apk("future", id, own + 1, 99, false, debug),
            Apk("stranger", id, own + 1, 29, false, other(stranger, "stranger")),
            Apk("rotated", id, own + 1, 29, false, arrayOf(*debug, "--next-signer", *other(rotated, "rotated"), "--lineage", lineage.path, "--rotation-min-sdk-version", "28")),
        ).forEach { apk ->
            val manifest = work.resolve("${apk.name}.xml")
            manifest.writeText(
                """<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="${apk.pkg}" android:versionCode="${apk.code}" android:versionName="${if (apk.code > own) "9.0.0" else "0.0.0"}">
                  |  <uses-sdk android:minSdkVersion="${apk.minSdk}" android:targetSdkVersion="37" />
                  |  <application android:hasCode="false" android:debuggable="${apk.debuggable}" />
                  |</manifest>""".trimMargin(),
            )
            val linked = work.resolve("${apk.name}-linked.apk")
            val aligned = work.resolve("${apk.name}-aligned.apk")
            run("$tools/aapt2", "link", "-I", platformJar.get(), "--manifest", manifest.path, "-o", linked.path)
            run("$tools/zipalign", "-p", "-f", "4", linked.path, aligned.path)
            run(*apksigner, "sign", *apk.signer, "--v4-signing-enabled", "false", "--out", out.resolve("${apk.name}.apk").path, aligned.path)
        }
        work.deleteRecursively()
    }
}

val makeUpdateTestApks = tasks.register<MakeUpdateTestApks>("makeUpdateTestApks") {
    val sdk = androidComponents.sdkComponents.sdkDirectory.get().asFile
    buildTools = sdk.resolve("build-tools/${android.buildToolsVersion}").path
    platformJar = androidComponents.sdkComponents.bootClasspath.map { jars -> jars.first { it.asFile.name == "android.jar" }.asFile.path }
    val signing = android.signingConfigs.getByName("debug")
    debugKeystore = (signing.storeFile ?: File(System.getProperty("user.home"), ".android/debug.keystore")).path
    debugStorePassword = signing.storePassword ?: "android"
    debugKeyAlias = signing.keyAlias ?: "androiddebugkey"
    debugKeyPassword = signing.keyPassword ?: "android"
    applicationId = android.defaultConfig.applicationId!!
    ownVersionCode = android.defaultConfig.versionCode!!
    outputDir = layout.buildDirectory.dir("generated/update-test")
    // Android Gradle makes the debug key, when there is none yet, before it signs the first debug APK.
    dependsOn("validateSigningDebug")
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchUblock, FetchUblock::outputDir)
        if (!playStore) {
            variant.sources.manifests.addStaticManifestFile("src/selfupdate/AndroidManifest.xml")
            variant.deviceTests.values.forEach { it.sources.assets?.addGeneratedSourceDirectory(makeUpdateTestApks, MakeUpdateTestApks::outputDir) }
        }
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
        // -PokapiVersionCode and -PokapiVersionName only make a newer debug build for trying an update by hand (ADR 0020).
        versionCode = providers.gradleProperty("okapiVersionCode").map(String::toInt).getOrElse(1)
        versionName = providers.gradleProperty("okapiVersionName").getOrElse("0.1.0")

        // The file of each release that fits this build: okapi-arm64-v8a.apk for phones and tablets.
        buildConfigField("String", "UPDATE_ASSET", "\"okapi-$geckoAbi.apk\"")
        // Where releases are asked for and downloaded from: GitHub, fixed. Only a debug build may
        // name a server on this device instead, with -PupdateServer=http://127.0.0.1:<port>, to try
        // an update by hand (ADR 0020).
        buildConfigField("String", "UPDATE_SERVER", "\"\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        // With -Pcoverage, the unit tests measure the lines they reach, for the report CI keeps
        // (createDebugUnitTestCoverageReport). JaCoCo's agent doesn't fit the configuration cache,
        // so a coverage build turns that off and other builds leave coverage out.
        debug {
            enableUnitTestCoverage = providers.gradleProperty("coverage").isPresent
            buildConfigField("String", "UPDATE_SERVER", "\"${providers.gradleProperty("updateServer").getOrElse("")}\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // Room writes each database version's schema here, for migrations and their tests.
    sourceSets["androidTest"].assets.directories.add("$projectDir/schemas")
    sourceSets["main"].kotlin.directories.add("src/$updateSources/java")
    if (!playStore) {
        sourceSets["test"].kotlin.directories.add("src/testSelfupdate/java")
        sourceSets["androidTest"].kotlin.directories.add("src/androidTestSelfupdate/java")
    }

    // Compressed inside the APK, which people download as it is from GitHub Releases: about 100 MB
    // instead of over 200 MB. Android unpacks the libraries when it installs the app.
    packaging {
        jniLibs.useLegacyPackaging = true
    }
    androidResources.noCompress += listOf("xpi", "ja")

    // The device tests run on Android 10 too, so lint's NewApi check reads them as well.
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
