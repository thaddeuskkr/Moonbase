plugins {
    java
    id("net.fabricmc.fabric-loom")
}

// Each target builds against the first release of its minor version and accepts that minor's later patch releases.
val minecraftVersion = project.name.removePrefix("fabric-")
val (fabricApiVersion, fabricLoaderVersion, placeholderVersion) = when (minecraftVersion) {
    "26.1" -> Triple("0.145.1+26.1", "0.18.4", "b3IPAHgB")
    "26.2" -> Triple("0.161.1+26.2", "0.18.4", "NDqH16LT")
    "26.3" -> Triple("0.161.0+26.3", "0.19.5", "lXytLqWj")
    "26.4" -> Triple("0.169.2+26.4", "0.20.1", "JQNA7QrS")
    else -> error("Unsupported Fabric target: $minecraftVersion")
}
val permissionsApiVersion = if (minecraftVersion == "26.4") "0.7.2" else "0.7.0"

val versionedSources: (File, String) -> Pair<List<File>, Set<File>> by rootProject.extra
val (fabricLayers, fabricReplaced) = versionedSources(rootProject.file("fabric-platform/src"), minecraftVersion)
val (commonLayers, commonReplaced) = versionedSources(rootProject.file("minecraft-common/src"), minecraftVersion)
val replacedSources = fabricReplaced + commonReplaced

val permissionsAccessWidener = fabricLayers.map { it.resolve("resources/vanilla-permissions.accesswidener") }.last(File::isFile)
loom {
    accessWidenerPath = permissionsAccessWidener
}

sourceSets {
    main {
        java.setSrcDirs(listOf(
            "fabric-platform/src/main/java",
            "fabric-platform/src/modern/java",
            "fabric-platform/src/permissions/java",
            "minecraft-common/src/main/java",
            "backend-common/src/main/java",
            "core/src/main/java",
            "placeholder-bridge/src/main/java",
            "placeholder-bridge/src/adventure/java"
        ).map(rootProject::file) + (fabricLayers + commonLayers).map { it.resolve("java") })
        java.exclude { it.file in replacedSources }
        resources.setSrcDirs(listOf(
            rootProject.file("fabric-platform/src/main/resources"),
            rootProject.file("minecraft-common/src/main/resources")
        ) + fabricLayers.map { it.resolve("resources") })
        resources.exclude { it.file in replacedSources }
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
    include(implementation("me.lucko:fabric-permissions-api:$permissionsApiVersion") {
        exclude(group = "net.fabricmc.fabric-api")
    })
    include(implementation("com.moandjiezana.toml:toml4j:0.7.2") {
        exclude(group = "com.google.code.gson", module = "gson")
    })
    compileOnly("maven.modrinth:placeholder-api:$placeholderVersion")
    compileOnly("net.kyori:adventure-text-minimessage:4.19.0")
    compileOnly("net.kyori:adventure-text-serializer-gson:4.19.0")
    compileOnly("net.luckperms:api:5.5")
    // Plasmo Voice's mc-slib, for its vanish visibility events.
    compileOnly("su.plo.slib:api-common:2.2.1") { isTransitive = false }
    compileOnly("su.plo.slib:api-server:2.2.1") { isTransitive = false }
    testImplementation(platform("org.junit:junit-bom:6.0.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.mockito:mockito-core:5.24.0")
    testImplementation("su.plo.slib:api-common:2.2.1") { isTransitive = false }
    // Plasmo Voice ships mc-slib with a relocated Kotlin; the plain artifact needs the standard library.
    testRuntimeOnly("org.jetbrains.kotlin:kotlin-stdlib:2.3.10")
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
        environment("MOONBASE_PROXY_URL", "http://127.0.0.1:25765")
        environment("MOONBASE_LINK_SECRET", "local-junit-bridge-secret-value-not-for-production")
        environment("VELOCITY_FORWARDING_SECRET", "local-junit-forwarding-secret")
    }
    processResources {
        val substitutions = mapOf("version" to project.version, "minecraftVersion" to minecraftVersion,
            "javaVersion" to 25, "fabricApiVersion" to fabricApiVersion, "fabricLoaderVersion" to fabricLoaderVersion)
        inputs.properties(substitutions)
        filesMatching(listOf("fabric.mod.json", "vanilla-permissions*.mixins.json")) { expand(substitutions) }
    }
    jar {
        archiveFileName.set("Moonbase-Fabric-$minecraftVersion-${project.version}.jar")
    }
}
