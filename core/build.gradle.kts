plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}
kotlin { jvmToolchain(21) }
dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
tasks.test {
    useJUnitPlatform()
    environment("FM1_TEST_FWSC", System.getenv("FM1_TEST_FWSC") ?: "")
    environment("FM1_TEST_CATALOG", System.getenv("FM1_TEST_CATALOG") ?: "")
}
