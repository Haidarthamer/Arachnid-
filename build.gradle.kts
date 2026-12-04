// Root build file: plugins are declared once here and applied by the modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// Convenience task so CI and developers can run every unit test group with one
// command: `gradle :core:test :app:testDebugUnitTest`.
tasks.register("allUnitTests") {
    group = "verification"
    description = "Runs the JVM core tests and the Android unit tests."
    dependsOn(":core:test", ":app:testDebugUnitTest")
}
