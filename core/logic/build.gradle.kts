import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(project(":core:model"))
    testImplementation(libs.junit)
}

tasks.test {
    // Golden fixtures produced by parity/golden.test.ts (Bun, running the web TypeScript).
    val golden = layout.buildDirectory.file("golden/quickadd.json").get().asFile
    inputs.files(golden).withPropertyName("goldenFixtures").optional()
    systemProperty("buh.golden", golden.absolutePath)
    // Parity tests must not depend on the machine's zone/locale.
    systemProperty("user.timezone", "Asia/Singapore")
    systemProperty("user.language", "en")
    systemProperty("user.country", "SG")
    testLogging { events("failed"); showStandardStreams = false; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
