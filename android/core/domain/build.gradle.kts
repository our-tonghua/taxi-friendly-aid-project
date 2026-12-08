plugins {
    id("tfa.jvm.library")
}

// Business rules and repository contracts. Pure Kotlin, so everything here is
// unit-tested on the JVM without an emulator.
dependencies {
    api(project(":core:common"))
    api(project(":core:model"))
}
