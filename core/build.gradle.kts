plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.3")
}

tasks.test {
    useJUnitPlatform()
}

tasks.register<JavaExec>("simulateFairbanks") {
    group = "verification"
    description = "Simulate road, trail, and recorded rides near Fairbanks"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("net.akadventure.bendcast.core.sim.SimulateMainKt")
    workingDir = rootProject.projectDir
}
