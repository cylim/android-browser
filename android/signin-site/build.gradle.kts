import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The sign-in test site: the app's device tests start it, and `./gradlew :signin-site:run` starts
// it on this machine for a person to sign in by hand. It uses only the JDK, and no app code.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}

// The Kotlin plugin adds its compiler plugin for .kts scripts, which this module has none of. Left
// out, the build needs no artifact the app's build doesn't already verify.
configurations.matching { it.name.startsWith("kotlinCompilerPluginClasspath") }.configureEach {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-scripting-compiler-embeddable")
}

application {
    mainClass = "app.jrny.signin.MainKt"
}
