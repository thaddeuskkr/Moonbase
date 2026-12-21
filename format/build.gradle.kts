plugins {
    java
    id("com.gradleup.shadow")
}

// Paper and Velocity compile the same sources against their own Adventure API.
// Mod loaders need a private copy, isolated from other mods and optional integrations.
dependencies {
    implementation("net.kyori:adventure-text-minimessage:4.26.1")
}

tasks.shadowJar {
    relocate("net.kyori", "dev.tkkr.moonbase.libs.kyori")
    exclude("org/jetbrains/**", "org/intellij/**", "META-INF/versions/**")
}

val embedded = configurations.create("embedded") {
    isCanBeResolved = false
}
artifacts.add(embedded.name, tasks.shadowJar)
