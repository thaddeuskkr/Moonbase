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

sourceSets.main {
    java.srcDir(rootProject.file("backend-common/src/main/java"))
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("META-INF/neoforge.mods.toml") { expand("version" to project.version) }
}

tasks.jar {
    archiveFileName.set("Apolune-NeoForge-26.3-${project.version}.jar")
}

sourceSets.main {
    java.srcDir(rootProject.file("minecraft-common/src/main/java"))
    java.srcDir(rootProject.file("minecraft-common/src/26.3/java"))
    resources.srcDir(rootProject.file("minecraft-common/src/main/resources"))
}

dependencies { compileOnly("net.luckperms:api:5.5") }

tasks.withType<Jar>().configureEach {
    from(rootProject.file("LICENSE-FabricProxy-Lite")) {
        into("META-INF/licenses")
        rename { "FabricProxy-Lite-MIT.txt" }
    }
}
