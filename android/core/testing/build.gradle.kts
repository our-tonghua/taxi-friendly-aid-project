plugins {
    id("tfa.android.library")
}

android {
    namespace = "com.taxifriendlyaid.core.testing"
}

// Test doubles and rules shared by the unit tests of every feature module.
dependencies {
    api(project(":core:domain"))
    api(project(":core:datastore"))
    api(libs.junit)
    api(libs.kotlinx.coroutines.test)
    api(libs.turbine)
}
