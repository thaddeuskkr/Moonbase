import com.github.jengelman.gradle.plugins.shadow.transformers.PreserveFirstFoundResourceTransformer
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

abstract class GeneratePluginBuildInfo : DefaultTask() {
    @get:Input
    abstract val pluginVersion: Property<String>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val escapedVersion = pluginVersion.get()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        val sourceFile = outputFile.get().asFile
        sourceFile.parentFile.mkdirs()
        sourceFile.writeText(
            """package dev.tkkr.moonbase.velocity;

public final class BuildInfo {
    public static final String VERSION = "$escapedVersion";

    private BuildInfo() {
    }
}
"""
        )
    }
}

plugins {
    java
    id("com.gradleup.shadow")
}

dependencies {
    implementation(project(":core"))
    implementation("net.dv8tion:JDA:6.8.0") {
        exclude(group = "org.slf4j", module = "slf4j-api")
        exclude(module = "opus-java")
        exclude(module = "tink")
    }

    compileOnly("com.velocitypowered:velocity-api:4.1.0-SNAPSHOT")
    annotationProcessor("com.velocitypowered:velocity-api:4.1.0-SNAPSHOT")
    compileOnly("net.luckperms:api:5.5")
    compileOnly("com.github.retrooper:packetevents-api:2.15.0")
    compileOnly("space.arim.libertybans:bans-api:1.2.0-M1-SNAPSHOT")

    implementation("org.mariadb.jdbc:mariadb-java-client:3.5.8") {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
    implementation("com.zaxxer:HikariCP:7.0.2") {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
    implementation("com.rabbitmq:amqp-client:5.34.0") {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
    implementation(platform("com.fasterxml.jackson:jackson-bom:2.21.5"))
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml")
    implementation(project(":yaml"))

    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")

    testImplementation(platform("org.junit:junit-bom:6.0.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("com.velocitypowered:velocity-api:4.1.0-SNAPSHOT")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))

val artifactVersion = project.version.toString()
val generatedBuildInfoDirectory = layout.buildDirectory.dir("generated/sources/build-info/java")
val generateBuildInfo = tasks.register<GeneratePluginBuildInfo>("generateBuildInfo") {
    pluginVersion.set(artifactVersion)
    outputFile.set(generatedBuildInfoDirectory.map {
        it.file("dev/tkkr/moonbase/velocity/BuildInfo.java")
    })
}

sourceSets.main {
    java.srcDir(generatedBuildInfoDirectory)
    java.srcDir(rootProject.file("placeholder-bridge/src/adventure/java"))
}

tasks.named<JavaCompile>("compileJava") {
    dependsOn(generateBuildInfo)
}

tasks.named("sourcesJar") {
    dependsOn(generateBuildInfo)
}

tasks {
    processTestResources {
        from(rootProject.file("docs")) {
            include("commands.md", "permissions.md")
            into("docs")
        }
    }
    withType<JavaCompile>().configureEach {
        options.release.set(25)
        options.compilerArgs.add("-Xlint:deprecation")
    }
    jar {
        archiveClassifier.set("dev")
    }
    shadowJar {
        archiveClassifier.set("")
        archiveFileName.set("Moonbase-Velocity-$artifactVersion.jar")
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        relocate("com.zaxxer.hikari", "dev.tkkr.moonbase.libs.hikari")
        relocate("org.mariadb.jdbc", "dev.tkkr.moonbase.libs.mariadb")
        mergeServiceFiles()
        // Core, YAML and Velocity carry identical project notices. Dependency metadata differs by jar.
        transform<PreserveFirstFoundResourceTransformer> {
            include("META-INF/licenses/Moonbase-GPL-3.0.txt", "META-INF/licenses/Third-Party-MIT.txt")
        }
        append("META-INF/LICENSE")
        append("META-INF/NOTICE")
        append("META-INF/io.netty.versions.properties")
        failOnDuplicateEntries.set(true)
    }
    build {
        dependsOn(shadowJar)
    }
}


sourceSets.main {
    java.srcDir(rootProject.file("backend-common/src/main/java"))
    java.srcDir(rootProject.file("format/src/main/java"))
    java.srcDir(rootProject.file("backend-common/src/adventure/java"))
}
