package com.taxifriendlyaid.buildlogic

import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

/** SDK levels and language targets shared by every module. Change them here only. */
internal object BuildConfiguration {
    const val COMPILE_SDK = 36
    const val TARGET_SDK = 36

    /** Android 8.0. Gives java.time and adaptive icons without desugaring or fallbacks. */
    const val MIN_SDK = 26

    val javaVersion: JavaVersion = JavaVersion.VERSION_17
    val jvmTarget: JvmTarget = JvmTarget.JVM_17
}

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

/** Settings common to the application module and every Android library module. */
internal fun Project.configureAndroidCommon(extension: CommonExtension) {
    extension.apply {
        compileSdk = BuildConfiguration.COMPILE_SDK

        defaultConfig.apply {
            minSdk = BuildConfiguration.MIN_SDK
            testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }

        compileOptions.apply {
            sourceCompatibility = BuildConfiguration.javaVersion
            targetCompatibility = BuildConfiguration.javaVersion
        }

        // JVM unit tests run against stubbed Android classes. Returning defaults
        // instead of throwing lets libraries that log through android.util.Log
        // (supabase-kt does) be exercised in plain unit tests.
        testOptions.unitTests.isReturnDefaultValues = true
    }

    // The Android Gradle plugin compiles Kotlin itself (built-in Kotlin) and
    // registers the `kotlin` extension, so no separate Kotlin Android plugin is applied.
    extensions.configure<KotlinAndroidProjectExtension> {
        compilerOptions {
            jvmTarget.set(BuildConfiguration.jvmTarget)
        }
    }

    dependencies {
        add("testImplementation", libs.findLibrary("junit").get())
    }

    configureUnitTests()
}

internal fun Project.configureUnitTests() {
    tasks.withType<Test>().configureEach {
        testLogging {
            events("failed", "skipped")
            // Full messages make CI failures readable without downloading the reports.
            exceptionFormat = TestExceptionFormat.FULL
            showStackTraces = true
        }
    }
}
