plugins {
    id("tfa.android.library")
    id("tfa.android.compose")
}

android {
    namespace = "com.taxifriendlyaid.core.ui"
}

// Feature-agnostic screen building blocks and user-facing messages for errors.
dependencies {
    api(project(":core:designsystem"))
    api(project(":core:domain"))
    implementation(libs.androidx.compose.material.icons.core)
}
