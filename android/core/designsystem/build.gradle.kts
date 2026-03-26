plugins {
    id("tfa.android.library")
    id("tfa.android.compose")
}

android {
    namespace = "com.taxifriendlyaid.core.designsystem"
}

dependencies {
    api(project(":core:model"))
}
