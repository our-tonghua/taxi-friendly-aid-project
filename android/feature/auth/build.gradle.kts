plugins {
    id("tfa.android.feature")
}

android {
    namespace = "com.taxifriendlyaid.feature.auth"
}

dependencies {
    // BackHandler, so leaving the set-new-password screen cancels the reset.
    implementation(libs.androidx.activity.compose)
}
