plugins {
    java
    id("net.minecraftforge.gradle")
}

// Each target builds against the first release of its minor version. Forge raises its major version with every
// Minecraft release, so the accepted Forge range covers the majors of that minor's patch releases.
val minecraftVersion = project.name.removePrefix("forge-")
val (forgeVersion, forgeVersionRange) = when (minecraftVersion) {
    "26.1" -> "26.1-62.0.9" to "[62,65)"
    "26.2" -> "26.2-65.1.7" to "[65,66)"
    "26.3" -> "26.3-66.0.0" to "[66,67)"
    "26.4" -> "26.4-67.0.0" to "[67,69)"
    else -> error("Unsupported Forge target: $minecraftVersion")
}
val minecraftVersionRange = minecraftVersion.split('.').let { (major, minor) -> "[$major.$minor,$major.${minor.toInt() + 1})" }

@Suppress("UNCHECKED_CAST")
val versionedSources = rootProject.extra["versionedSources"] as (File, String) -> Pair<List<File>, Set<File>>
val (commonLayers, replacedSources) = versionedSources(rootProject.file("minecraft-common/src"), minecraftVersion)
// Since 26.4 a mixin config adapts Moonbase's command requirements; earlier targets have none.
val commandMixins = commonLayers.any { it.resolve("resources/moonbase-commands.mixins.json").isFile }
val platformDir = rootProject.layout.projectDirectory.dir("forge-platform")

sourceSets {
    main {
        java.setSrcDirs(listOf(
            platformDir.dir("src/main/java"),
            platformDir.dir("src/modern_events/java"),
            platformDir.dir("src/identifier/java"),
            platformDir.dir("src/official_mixin/java"),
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

minecraft {
    runs {
        register("server") {
            workingDir.convention(rootProject.layout.projectDirectory.dir("run/${project.name}"))
            args("--nogui")
            systemProperty("eventbus.api.strictRuntimeChecks", "true")
            mods {
                register("moonbase") { source(sourceSets.main.get()) }
            }
        }
    }
}

repositories {
    maven("https://api.modrinth.com/maven") { content { includeModule("maven.modrinth", "tab-was-taken") } }
    minecraft.mavenizer(this)
    maven(fg.forgeMaven)
    maven(fg.minecraftLibsMaven)
    maven("https://repo.plasmoverse.com/releases") {
        content {
            includeGroup("su.plo.slib")
            includeGroup("su.plo.voice")
            includeGroup("su.plo.voice.api")
        }
    }
    mavenCentral()
}

dependencies {
    implementation(minecraft.dependency("net.minecraftforge:forge:$forgeVersion"))
    compileOnly("net.luckperms:api:5.5")
    // Plasmo Voice's mc-slib, for its vanish visibility events.
    compileOnly("su.plo.slib:api-server:2.2.1") { isTransitive = false }
    testImplementation(platform("org.junit:junit-bom:6.0.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.processResources {
    val substitutions = mapOf("version" to project.version, "minecraftVersionRange" to minecraftVersionRange,
        "forgeVersionRange" to forgeVersionRange, "javaVersion" to 25)
    inputs.properties(substitutions)
    filesMatching("META-INF/mods.toml") { expand(substitutions) }
}

tasks.jar {
    archiveFileName.set("Moonbase-Forge-$minecraftVersion-${project.version}.jar")
    manifest {
        attributes["MixinConfigs"] = "moonbase-forge.mixins.json,moonbase-signed.mixins.json,moonbase-forwarding.mixins.json" +
            if (commandMixins) ",moonbase-commands.mixins.json" else ""
    }
}
