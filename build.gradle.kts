plugins {
    base
    id("com.gradleup.shadow") version "9.5.1" apply false
    id("net.minecraftforge.gradle") version "7.0.36" apply false
    id("net.neoforged.moddev") version "2.0.150" apply false
}

allprojects {
    group = "dev.tkkr.moonbase"
    version = providers.gradleProperty("projectVersion").get()
}

/**
 * Resolves the version-specific source layers under [base] for a Minecraft [version]. Each layer directory is named
 * after the first release that needs its files and holds only the files that changed in that release. A target uses
 * every layer up to its own version, and a file in a newer layer replaces the file at the same relative path in an
 * older one. Returns the layers, oldest first, and the replaced files to exclude from the source set.
 */
fun versionedSources(base: File, version: String): Pair<List<File>, Set<File>> {
    fun parts(text: String) = text.split('.').map(String::toInt)
    val order = Comparator<List<Int>> { left, right ->
        left.zip(right).map { (a, b) -> a.compareTo(b) }.firstOrNull { it != 0 } ?: left.size.compareTo(right.size)
    }
    val target = parts(version)
    val layers = base.listFiles { file -> file.isDirectory && file.name.matches(Regex("\\d+(\\.\\d+)+")) }.orEmpty()
        .filter { order.compare(parts(it.name), target) <= 0 }
        .sortedWith(compareBy(order) { parts(it.name) })
    check(layers.isNotEmpty()) { "No version-specific sources in $base for Minecraft $version" }
    val replaced = mutableSetOf<File>()
    val newest = mutableMapOf<String, File>()
    for (layer in layers) {
        layer.walkTopDown().filter(File::isFile).forEach { file ->
            newest.put(file.relativeTo(layer).invariantSeparatorsPath, file)?.let(replaced::add)
        }
    }
    return layers to replaced
}
extra["versionedSources"] = ::versionedSources

val thirdPartyNoticeText = providers.fileContents(layout.projectDirectory.file("README.md")).asText.map { readme ->
    val heading = "### Third-party MIT notices\n\n```text\n"
    check(heading in readme) { "README.md is missing the third-party notices" }
    readme.substringAfter(heading).substringBefore("\n```") + "\n"
}
val thirdPartyNoticeFile = layout.buildDirectory.file("generated/notices/Third-Party-MIT.txt")
val thirdPartyNotices = tasks.register("generateThirdPartyNotices") {
    inputs.property("noticeText", thirdPartyNoticeText)
    outputs.file(thirdPartyNoticeFile)
    doLast {
        val file = thirdPartyNoticeFile.get().asFile
        file.parentFile.mkdirs()
        file.writeText(thirdPartyNoticeText.get())
    }
}

val backendVersion = tasks.register("generateBackendVersion") {
    val artifactVersion = project.version.toString()
    val output = layout.buildDirectory.file("generated/backend/moonbase-version.txt")
    inputs.property("version", artifactVersion)
    outputs.file(output)
    doLast {
        val file = output.get().asFile
        file.parentFile.mkdirs()
        file.writeText(artifactVersion)
    }
}

subprojects {
    plugins.withType<JavaPlugin> {
        extensions.configure<JavaPluginExtension> {
            toolchain.languageVersion.set(JavaLanguageVersion.of(25))
            withSourcesJar()
        }
        tasks.withType<JavaCompile>().configureEach {
            options.encoding = "UTF-8"
            options.release.set(25)
        }
        if (name !in setOf("core", "yaml", "format")) {
            dependencies.add("compileOnly", "maven.modrinth:tab-was-taken:HlsRTW5F")
            // The installed voice plugins supply these classes, including on standalone servers.
            listOf(
                "su.plo.voice.addon:groups-api:2.0.0-beta.2",
                "su.plo.voice.api:server-proxy-common:2.2.0",
                "su.plo.voice.api:common:2.2.0",
                "su.plo.voice:protocol:2.2.0",
                "su.plo.slib:api-common:2.2.1",
                "org.jetbrains.kotlin:kotlin-stdlib:2.3.10"
            ).forEach { module ->
                dependencies.add("compileOnly", dependencies.create(module) { isTransitive = false })
            }
        }
        if (name !in setOf("core", "velocity", "yaml", "format")) {
            val embedded = configurations.create("embeddedBackend") { isCanBeConsumed = false }
            val modules = if (name == "paper-platform") listOf(":yaml") else listOf(":yaml", ":format")
            for (module in modules) {
                dependencies.add(embedded.name, dependencies.project(mapOf("path" to module, "configuration" to "embedded")))
            }
            dependencies.add("implementation", files(embedded))
            tasks.named<Jar>("jar") {
                from(backendVersion) { into("dev/tkkr/moonbase/link") }
                dependsOn(embedded)
                from(embedded.elements.map { files -> files.map { zipTree(it) } }) {
                    include("dev/tkkr/moonbase/**", "META-INF/licenses/SnakeYAML*",
                            "META-INF/licenses/Adventure*", "META-INF/licenses/Examination*")
                }
            }
        }
        tasks.withType<Test>().configureEach { useJUnitPlatform() }
        tasks.withType<Jar>().configureEach {
            from(rootProject.file("LICENSE")) { into("META-INF/licenses"); rename { "Moonbase-GPL-3.0.txt" } }
            from(thirdPartyNotices) { into("META-INF/licenses") }
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
        }
    }
}

val releaseProjects = subprojects.filter { it.name !in setOf("core", "yaml", "format") }
tasks.register<Sync>("releaseArtifacts") {
    group = "build"
    description = "Stages the selected Moonbase runtime jars in build/releases."
    duplicatesStrategy = DuplicatesStrategy.FAIL
    for (target in releaseProjects) {
        val jarTask = if (target.name == "velocity") "shadowJar" else "jar"
        dependsOn("${target.path}:$jarTask")
        from(target.layout.buildDirectory.dir("libs")) {
            include("Moonbase-*-${target.version}.jar")
        }
    }
    into(layout.buildDirectory.dir("releases"))
}
