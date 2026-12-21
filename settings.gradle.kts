import groovy.json.JsonSlurper

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        maven("https://maven.fabricmc.net/")
        maven("https://maven.minecraftforge.net/")
        maven("https://maven.neoforged.net/releases/")
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
        maven("https://maven.fabricmc.net/")
        maven("https://maven.neoforged.net/releases/")
        maven("https://mvn-repo.arim.space/affero-gpl3/")
        maven("https://mvn-repo.arim.space/lesser-gpl3/")
        maven("https://repo.extendedclip.com/releases/") { content { includeGroup("me.clip") } }
        maven("https://repo.codemc.io/repository/maven-releases/") {
            content { includeModule("com.github.retrooper", "packetevents-api") }
        }
        maven("https://repo.plasmoverse.com/releases") {
            content {
                includeGroup("su.plo.slib")
                includeGroup("su.plo.voice")
                includeGroup("su.plo.voice.api")
            }
        }
        maven("https://api.modrinth.com/maven") { content {
                includeModule("maven.modrinth", "placeholder-api")
                includeModule("maven.modrinth", "tab-was-taken")
            } }
    }
}

plugins {
    id("fabric-loom") version "1.19.7"
}

rootProject.name = "Moonbase"

val targetManifest = providers.fileContents(layout.settingsDirectory.file("gradle/platform-targets.json")).asText.get()
val platformTargets = (JsonSlurper().parseText(targetManifest) as Map<*, *>).map { (platform, targets) ->
    (platform as String) to (targets as List<*>).map { it as String }
}
val backendTargets = platformTargets.flatMap { (_, targets) -> targets }
val projectNames = listOf("core", "velocity") + backendTargets
require(projectNames.size == projectNames.toSet().size) { "Duplicate project in the platform target manifest" }

val buildProjects = providers.gradleProperty("releaseBuildProjects").orNull?.let { projects ->
    val selected = projects.trim().split(Regex("\\s+")).map { it.removePrefix(":") }.toSet()
    require(selected.all { it in projectNames }) { "Unknown build projects: ${selected - projectNames.toSet()}" }
    if ("velocity" in selected) selected + "core" else selected
} ?: projectNames.toSet()

if (buildProjects.any { it != "core" }) include("yaml")
if (buildProjects.any { it in backendTargets && it != "paper-platform" }) include("format")
include(listOf("core", "velocity").filter { it in buildProjects })
for ((platform, targets) in platformTargets) {
    for (target in targets.filter { it in buildProjects }) {
        include(target)
        project(":$target").apply {
            projectDir = file("$platform-targets/$target")
            buildFileName = "../../$platform-platform/build.gradle.kts"
        }
    }
}
