plugins {
    java
    id("net.minecraftforge.gradle")
}

sourceSets.main {
    java.srcDirs("src/modern_events/java", "src/identifier/java", "src/official_mixin/java")
    java.srcDir(rootProject.file("backend-common/src/main/java"))
    java.srcDir(rootProject.file("minecraft-common/src/main/java"))
    java.srcDir(rootProject.file("minecraft-common/src/26.3/java"))
    resources.srcDir(rootProject.file("minecraft-common/src/main/resources"))
}

minecraft {
    runs {
        register("server") {
            workingDir.convention(rootProject.layout.projectDirectory.dir("run/forge-platform"))
            args("--nogui")
            systemProperty("eventbus.api.strictRuntimeChecks", "true")
            mods {
                register("apolune") { source(sourceSets.main.get()) }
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
    archiveFileName.set("Apolune-Forge-26.3-${project.version}.jar")
    manifest {
        attributes["MixinConfigs"] = "apolune-forge.mixins.json,apolune-signed.mixins.json"
    }
}
