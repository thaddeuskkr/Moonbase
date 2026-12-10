plugins {
    java
    id("net.neoforged.moddev")
}

neoForge {
    version = "26.3.0.119"
    mods {
        register("apolune") { sourceSet(sourceSets.main.get()) }
    }
}

val platformDir = rootProject.layout.projectDirectory.dir("neoforge-platform")

sourceSets {
    main {
        java.setSrcDirs(listOf(
            platformDir.dir("src/main/java"),
            rootProject.file("backend-common/src/main/java"),
            rootProject.file("core/src/main/java"),
            rootProject.file("placeholder-bridge/src/main/java"),
            rootProject.file("minecraft-common/src/main/java"),
            rootProject.file("minecraft-common/src/26.3/java")
        ))
        resources.setSrcDirs(listOf(
            platformDir.dir("src/main/resources"),
            rootProject.file("minecraft-common/src/main/resources")
        ))
    }
    test {
        java.setSrcDirs(listOf(platformDir.dir("src/test/java")))
        resources.setSrcDirs(listOf(platformDir.dir("src/test/resources")))
    }
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("META-INF/neoforge.mods.toml") { expand("version" to project.version) }
}

tasks.jar {
    archiveFileName.set("Apolune-NeoForge-26.3-${project.version}.jar")
}

dependencies { compileOnly("net.luckperms:api:5.5") }

tasks.withType<Jar>().configureEach {
    from(rootProject.file("LICENSE-FabricProxy-Lite")) {
        into("META-INF/licenses")
        rename { "FabricProxy-Lite-MIT.txt" }
    }
}
