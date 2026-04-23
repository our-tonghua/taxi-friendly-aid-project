plugins {
    id("tfa.android.feature")
}

android {
    namespace = "com.taxifriendlyaid.feature.profile"
}

dependencies {
    // The theme choice is a device preference, not part of the account.
    implementation(project(":core:datastore"))
    implementation(libs.androidx.compose.material.icons.core)
    // The system file picker for driver documents.
    implementation(libs.androidx.activity.compose)
}
