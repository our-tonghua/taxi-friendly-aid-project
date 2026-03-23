import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `kotlin-dsl`
}

group = "com.taxifriendlyaid.buildlogic"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.kotlin.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("androidApplication") {
            id = "tfa.android.application"
            implementationClass = "com.taxifriendlyaid.buildlogic.AndroidApplicationConventionPlugin"
        }
        register("androidLibrary") {
            id = "tfa.android.library"
            implementationClass = "com.taxifriendlyaid.buildlogic.AndroidLibraryConventionPlugin"
        }
        register("androidCompose") {
            id = "tfa.android.compose"
            implementationClass = "com.taxifriendlyaid.buildlogic.AndroidComposeConventionPlugin"
        }
        register("androidHilt") {
            id = "tfa.android.hilt"
            implementationClass = "com.taxifriendlyaid.buildlogic.AndroidHiltConventionPlugin"
        }
        register("androidFeature") {
            id = "tfa.android.feature"
            implementationClass = "com.taxifriendlyaid.buildlogic.AndroidFeatureConventionPlugin"
        }
        register("jvmLibrary") {
            id = "tfa.jvm.library"
            implementationClass = "com.taxifriendlyaid.buildlogic.JvmLibraryConventionPlugin"
        }
    }
}
