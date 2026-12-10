plugins {
    java
    id("net.fabricmc.fabric-loom")
}

val minecraftVersion = project.name.removePrefix("fabric-")
val (fabricApiVersion, fabricLoaderVersion, placeholderVersion) = when (minecraftVersion) {
    "26.3" -> Triple("0.161.0+26.3", "0.19.5", "lXytLqWj")
    "26.4" -> Triple("0.169.2+26.4", "0.20.1", "JQNA7QrS")
    else -> error("Unsupported Fabric target: $minecraftVersion")
}

sourceSets {
    main {
        java.setSrcDirs(listOf(
            "fabric-platform/src/main/java",
            "fabric-platform/src/modern/java",
            "fabric-platform/src/$minecraftVersion/java",
            "minecraft-common/src/main/java",
            "minecraft-common/src/$minecraftVersion/java",
            "backend-common/src/main/java",
            "core/src/main/java",
            "placeholder-bridge/src/main/java",
            "placeholder-bridge/src/adventure/java"
        ).map(rootProject::file))
        resources.setSrcDirs(listOf(
            rootProject.file("fabric-platform/src/main/resources"),
            rootProject.file("minecraft-common/src/main/resources")
        ))
    }
    test {
        java.setSrcDirs(listOf(rootProject.file("fabric-platform/src/test/java")))
        resources.setSrcDirs(listOf(rootProject.file("fabric-platform/src/test/resources")))
    }
}

dependencies {
    minecraft("com.mojang:minecraft:$minecraftVersion")
    implementation("net.fabricmc:fabric-loader:$fabricLoaderVersion")
    implementation("net.fabricmc.fabric-api:fabric-api:$fabricApiVersion")
    compileOnly("maven.modrinth:placeholder-api:$placeholderVersion")
    compileOnly("net.kyori:adventure-text-minimessage:4.19.0")
    compileOnly("net.kyori:adventure-text-serializer-gson:4.19.0")
    compileOnly("net.luckperms:api:5.5")
    testImplementation(platform("org.junit:junit-bom:6.0.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.mockito:mockito-core:5.24.0")
    testRuntimeOnly("net.fabricmc:fabric-loader-junit:$fabricLoaderVersion")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

val prepareTestRuntime = tasks.register<Copy>("prepareTestRuntime") {
    from(rootProject.file("fabric-platform/src/test/config"))
    into(layout.buildDirectory.dir("test-run/config"))
}

tasks {
    test {
        dependsOn(prepareTestRuntime)
        include("**/*Test.class")
        workingDir(layout.buildDirectory.dir("test-run"))
        systemProperty("fabric.side", "server")
        environment("APOLUNE_PROXY_URL", "http://127.0.0.1:25765")
        environment("APOLUNE_LINK_SECRET", "local-junit-bridge-secret-value-not-for-production")
        environment("VELOCITY_FORWARDING_SECRET", "local-junit-forwarding-secret")
    }
    processResources {
        val substitutions = mapOf("version" to project.version, "minecraftVersion" to minecraftVersion,
            "javaVersion" to 25, "fabricApiVersion" to fabricApiVersion, "fabricLoaderVersion" to fabricLoaderVersion)
        inputs.properties(substitutions)
        filesMatching("fabric.mod.json") { expand(substitutions) }
    }
    jar {
        archiveFileName.set("Apolune-Fabric-$minecraftVersion-${project.version}.jar")
    }
    withType<Jar>().configureEach {
        from(rootProject.file("LICENSE-FabricProxy-Lite")) {
            into("META-INF/licenses")
            rename { "FabricProxy-Lite-MIT.txt" }
        }
        from(rootProject.file("LICENSE-VanillaPermissions")) {
            into("META-INF/licenses")
            rename { "VanillaPermissions-MIT.txt" }
        }
    }
}
