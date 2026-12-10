import com.modrinth.minotaur.dependencies.ModDependency

plugins {
    base
    id("com.modrinth.minotaur") version "2.10.0"
}

val metadata = providers.environmentVariable("MOONBASE_MODRINTH_METADATA").get()
val publication = groovy.json.JsonSlurper().parseText(metadata) as Map<*, *>
fun text(key: String) = publication[key] as String
fun items(key: String) = (publication[key] as? List<*>)?.map { it as String }.orEmpty()

modrinth {
    token.set(providers.environmentVariable("MODRINTH_TOKEN").orElse(""))
    projectId.set(text("project"))
    versionNumber.set(text("number"))
    versionName.set(text("name"))
    versionType.set(text("type"))
    environment.set("dedicated_server_only")
    changelog.set(project.file(text("changelog")).readText())
    file.set(project.file(text("path")))
    loaders.set(items("loaders"))
    gameVersions.set(items("gameVersions"))
    dependencies.addAll(items("required").map { ModDependency(it, "required") })
    dependencies.addAll(items("optional").map { ModDependency(it, "optional") })
    autoAddDependsOn.set(false)
    detectLoaders.set(false)
    debugMode.set(publication["preview"] == true)
}
