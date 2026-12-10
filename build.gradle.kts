plugins {
    base
    id("com.gradleup.shadow") version "9.5.1" apply false
    id("net.minecraftforge.gradle") version "7.0.36" apply false
    id("net.neoforged.moddev") version "2.0.150" apply false
}

allprojects {
    group = "dev.tkkr.apolune"
    version = providers.gradleProperty("projectVersion").get()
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
            from(rootProject.file("LICENSE")) { into("META-INF/licenses"); rename { "Apolune-GPL-3.0.txt" } }
            from(rootProject.file("LICENSE-tkChat")) { into("META-INF/licenses"); rename { "tkChat-MIT.txt" } }
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
        }
    }
}

val releaseProjects = subprojects.filter { it.name != "core" }
tasks.register<Sync>("releaseArtifacts") {
    group = "build"
    description = "Stages the selected Apolune runtime jars in build/releases."
    duplicatesStrategy = DuplicatesStrategy.FAIL
    for (target in releaseProjects) {
        val jarTask = if (target.name == "velocity") "shadowJar" else "jar"
        dependsOn("${target.path}:$jarTask")
        from(target.layout.buildDirectory.dir("libs")) {
            include("Apolune-*-${target.version}.jar")
        }
    }
    into(layout.buildDirectory.dir("releases"))
}
