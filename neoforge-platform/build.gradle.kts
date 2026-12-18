plugins {
    java
    id("net.neoforged.moddev")
}

// Each target builds against the first release of its minor version and accepts that minor's later patch releases.
val minecraftVersion = project.name.removePrefix("neoforge-")
val neoForgeVersion = when (minecraftVersion) {
    "26.1" -> "26.1.0.19-beta"
    "26.2" -> "26.2.0.95"
    "26.3" -> "26.3.0.119"
    "26.4" -> "26.4.0.4-beta"
    else -> error("Unsupported NeoForge target: $minecraftVersion")
}
val minecraftVersionRange = minecraftVersion.split('.').let { (major, minor) -> "[$major.$minor,$major.${minor.toInt() + 1})" }

@Suppress("UNCHECKED_CAST")
val versionedSources = rootProject.extra["versionedSources"] as (File, String) -> Pair<List<File>, Set<File>>
val (commonLayers, replacedSources) = versionedSources(rootProject.file("minecraft-common/src"), minecraftVersion)

neoForge {
    version = neoForgeVersion
    mods {
        register("moonbase") { sourceSet(sourceSets.main.get()) }
    }
}

// Since 26.4 a mixin config adapts Moonbase's command requirements; earlier targets have none.
val commandMixins = commonLayers.any { it.resolve("resources/moonbase-commands.mixins.json").isFile }
val platformDir = rootProject.layout.projectDirectory.dir("neoforge-platform")

sourceSets {
    main {
        java.setSrcDirs(listOf(
            platformDir.dir("src/main/java"),
            rootProject.file("backend-common/src/main/java"),
            rootProject.file("core/src/main/java"),
            rootProject.file("placeholder-bridge/src/main/java"),
            rootProject.file("minecraft-common/src/forge/java"),
            rootProject.file("minecraft-common/src/main/java")
        ) + commonLayers.map { it.resolve("java") })
        java.exclude { it.file in replacedSources }
        resources.setSrcDirs(listOf(
            platformDir.dir("src/main/resources"),
            rootProject.file("minecraft-common/src/forge/resources"),
            rootProject.file("minecraft-common/src/main/resources")
        ) + commonLayers.map { it.resolve("resources") })
        resources.exclude { it.file in replacedSources }
    }
    test {
        java.setSrcDirs(listOf(platformDir.dir("src/test/java")))
        resources.setSrcDirs(listOf(platformDir.dir("src/test/resources")))
    }
}

tasks.processResources {
    val substitutions = mapOf("version" to project.version, "minecraftVersionRange" to minecraftVersionRange,
        "commandMixins" to if (commandMixins) "\n[[mixins]]\nconfig = \"moonbase-commands.mixins.json\"\n" else "")
    inputs.properties(substitutions)
    filesMatching("META-INF/neoforge.mods.toml") { expand(substitutions) }
}

tasks.jar {
    archiveFileName.set("Moonbase-NeoForge-$minecraftVersion-${project.version}.jar")
}

// The NeoForge plugin declares project repositories, so the settings repositories do not apply here.
repositories {
    mavenCentral {
        content {
            includeGroup("su.plo.voice.addon")
            includeModule("org.jetbrains.kotlin", "kotlin-stdlib")
        }
    }
    maven("https://api.modrinth.com/maven") { content { includeModule("maven.modrinth", "tab-was-taken") } }
    maven("https://repo.plasmoverse.com/releases") {
        content {
            includeGroup("su.plo.slib")
            includeGroup("su.plo.voice")
            includeGroup("su.plo.voice.api")
        }
    }
}

dependencies {
    compileOnly("net.luckperms:api:5.5")
    // Plasmo Voice's mc-slib, for its vanish visibility events.
    compileOnly("su.plo.slib:api-server:2.2.1") { isTransitive = false }
}
