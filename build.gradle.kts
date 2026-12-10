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
        tasks.withType<Test>().configureEach { useJUnitPlatform() }
        tasks.withType<Jar>().configureEach {
            from(rootProject.file("LICENSE")) { into("META-INF/licenses"); rename { "Moonbase-GPL-3.0.txt" } }
            from(thirdPartyNotices) { into("META-INF/licenses") }
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
        }
    }
}

val releaseProjects = subprojects.filter { it.name != "core" }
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
