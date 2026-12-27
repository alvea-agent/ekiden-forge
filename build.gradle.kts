plugins {
    kotlin("jvm") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
    id("dev.detekt") version "2.0.0-alpha.8"
    application
}

repositories { mavenCentral() }

dependencies {
    implementation("org.apache.pdfbox:pdfbox:3.0.8")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.postgresql:postgresql:42.7.15")
    testImplementation("io.kotest:kotest-runner-junit5:6.3.0")
    testImplementation("io.kotest:kotest-assertions-core:6.3.0")
    testImplementation("io.kotest:kotest-property:6.3.0")
}

kotlin { jvmToolchain(21) }

application { mainClass.set("ekiden.MainKt") }

tasks.test { useJUnitPlatform() }

detekt { buildUponDefaultConfig.set(true) }
