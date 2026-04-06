plugins {
    id("tfa.android.library")
    id("tfa.android.hilt")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.taxifriendlyaid.core.data"
}

// Supabase-backed implementations of the core:domain repositories. Nothing
// outside this module and core:network sees a Supabase type.
dependencies {
    api(project(":core:domain"))
    implementation(project(":core:network"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
}
