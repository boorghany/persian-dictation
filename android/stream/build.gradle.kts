// Server-side tool: recognizes 16 kHz / 16-bit / mono PCM read from stdin as it arrives (e.g. a phone's
// microphone relayed by a server) and prints JSON lines. `./gradlew :stream:installDist`.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("local.voice2text.stream.MainKt")
}

dependencies {
    implementation(project(":core"))
}
