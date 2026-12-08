package com.taxifriendlyaid.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

/**
 * `tfa.jvm.library` — pure Kotlin modules with no Android dependency.
 * Domain models and business rules live in these so they can be unit-tested
 * on the JVM without an emulator.
 */
class JvmLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("org.jetbrains.kotlin.jvm")

            extensions.configure<JavaPluginExtension> {
                sourceCompatibility = BuildConfiguration.javaVersion
                targetCompatibility = BuildConfiguration.javaVersion
            }

            extensions.configure<KotlinJvmProjectExtension> {
                compilerOptions {
                    jvmTarget.set(BuildConfiguration.jvmTarget)
                }
            }

            dependencies {
                add("testImplementation", libs.findLibrary("junit").get())
            }

            configureUnitTests()
        }
    }
}
