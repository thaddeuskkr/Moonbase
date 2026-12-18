plugins {
    java
    id("com.gradleup.shadow")
}

dependencies {
    implementation("org.yaml:snakeyaml:2.6")
}

// Class loaders on modded servers can see other mods' resources. Use a private path for our templates.
tasks.processResources {
    from(rootProject.file("velocity/src/main/resources")) {
        include("config.yml", "messages.yml")
        into("dev/tkkr/moonbase/config")
    }
}

// Backends embed an isolated parser. Velocity already ships SnakeYAML with Jackson.
tasks.shadowJar {
    relocate("org.yaml.snakeyaml", "dev.tkkr.moonbase.libs.snakeyaml")
    exclude("META-INF/versions/**")
}

val embedded = configurations.create("embedded") {
    isCanBeResolved = false
}
artifacts.add(embedded.name, tasks.shadowJar)
