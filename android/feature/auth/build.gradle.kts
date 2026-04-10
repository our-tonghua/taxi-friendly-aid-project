plugins {
    id("tfa.android.feature")
}

android {
    namespace = "com.taxifriendlyaid.feature.auth"
}

dependencies {
    // BackHandler, so leaving the set-new-password screen cancels the reset.
    implementation(libs.androidx.activity.compose)
    // Sign in with Google through Credential Manager.
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
}
