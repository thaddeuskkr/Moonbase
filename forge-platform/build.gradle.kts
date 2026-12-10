plugins {
    java
    id("net.minecraftforge.gradle")
}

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
    minecraft.mavenizer(this)
    maven(fg.forgeMaven)
    maven(fg.minecraftLibsMaven)
    mavenCentral()
}

dependencies {
    implementation(minecraft.dependency("net.minecraftforge:forge:26.3-66.0.0"))
    compileOnly("net.luckperms:api:5.5")
    testImplementation(platform("org.junit:junit-bom:6.0.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.processResources {
    val substitutions = mapOf("version" to project.version, "minecraftVersionRange" to "[26.3,26.4)",
        "forgeVersionRange" to "[66,67)", "javaVersion" to 25)
    inputs.properties(substitutions)
    filesMatching("META-INF/mods.toml") { expand(substitutions) }
}

tasks.jar {
    archiveFileName.set("Moonbase-Forge-26.3-${project.version}.jar")
    manifest {
        attributes["MixinConfigs"] = "moonbase-forge.mixins.json,moonbase-signed.mixins.json"
    }
}
