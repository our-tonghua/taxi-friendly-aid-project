// Plugins are declared here once, without being applied, so every module
// resolves the same versions. Modules apply the `tfa.*` convention plugins
// from build-logic rather than configuring Android and Kotlin themselves.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
