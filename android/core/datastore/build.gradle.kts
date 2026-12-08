plugins {
    id("tfa.android.library")
    id("tfa.android.hilt")
}

android {
    namespace = "com.taxifriendlyaid.core.datastore"
}

dependencies {
    api(project(":core:model"))

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
}
