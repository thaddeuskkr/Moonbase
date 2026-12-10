plugins {
    java
}

val paperSources = listOf(
    rootProject.file("paper-platform/src/main/java"),
    rootProject.file("placeholder-bridge/src/main/java"),
    rootProject.file("placeholder-bridge/src/adventure/java")
)

sourceSets {
    main {
        java.setSrcDirs(paperSources)
        resources.setSrcDirs(listOf(rootProject.file("paper-platform/src/main/resources")))
    }
    test {
        java.setSrcDirs(listOf(rootProject.file("paper-platform/src/test/java")))
    }
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.3-alpha")
    compileOnly("me.clip:placeholderapi:2.12.3") { isTransitive = false }
    testImplementation("io.papermc.paper:paper-api:26.3.build.3-alpha")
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
        inputs.property("apiVersion", "26.3")
        expand(
            mapOf(
                "version" to artifactVersion,
                "apiVersion" to "26.3"
            )
        )
    }
    jar {
        archiveFileName.set("Moonbase-Paper-26.3-$artifactVersion.jar")
    }
}


sourceSets.main {
    java.srcDir(rootProject.file("backend-common/src/main/java"))
    java.srcDir(rootProject.file("core/src/main/java"))
}
