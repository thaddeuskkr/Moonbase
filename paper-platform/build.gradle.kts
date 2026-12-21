plugins {
    java
}

val paperSources = listOf(
    rootProject.file("paper-platform/src/main/java"),
    rootProject.file("placeholder-bridge/src/main/java"),
    rootProject.file("placeholder-bridge/src/adventure/java")
)

// Paper supplies these internal types. Only compile against their sleep-related signatures.
val sleepApi = sourceSets.create("sleepApi") {
    java.setSrcDirs(listOf(rootProject.file("paper-platform/src/sleepApi/java")))
}

sourceSets {
    main {
        java.setSrcDirs(paperSources)
        resources.setSrcDirs(listOf(rootProject.file("paper-platform/src/main/resources")))
    }
    test {
        java.setSrcDirs(listOf(rootProject.file("paper-platform/src/test/java")))
    }
}

// Paper and Purpur share one jar. It builds against the oldest supported API and declares that API version, so
// every later 26.x server loads it. Paper's first 26.x release is 26.1.1.
val paperApiVersion = "26.1.1.build.29-alpha"
val pluginApiVersion = "26.1.1"

dependencies {
    compileOnly(sleepApi.output)
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
    compileOnly("me.clip:placeholderapi:2.12.3") { isTransitive = false }
    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
    testImplementation(platform("org.junit:junit-bom:6.0.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.mockito:mockito-core:5.24.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

val artifactVersion = project.version.toString()

tasks {
    withType<JavaCompile>().configureEach {
        options.release.set(25)
    }
    processResources {
        inputs.property("version", artifactVersion)
        inputs.property("apiVersion", pluginApiVersion)
        expand(
            mapOf(
                "version" to artifactVersion,
                "apiVersion" to pluginApiVersion
            )
        )
    }
    jar {
        archiveFileName.set("Moonbase-Paper-$artifactVersion.jar")
    }
}


sourceSets.main {
    java.srcDir(rootProject.file("backend-common/src/main/java"))
    java.srcDir(rootProject.file("format/src/main/java"))
    java.srcDir(rootProject.file("backend-common/src/adventure/java"))
    java.srcDir(rootProject.file("core/src/main/java"))
}
