package com.taxifriendlyaid.buildlogic

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/** `tfa.android.library` — any module that needs Android APIs or resources. */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.library")

            extensions.configure<LibraryExtension> {
                configureAndroidCommon(this)
                // Library resources are prefixed with the module path
                // (core_designsystem_...) so merged resources never collide.
                resourcePrefix = path.removePrefix(":").replace(':', '_') + "_"
            }
        }
    }
}
