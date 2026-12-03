// Podium para escritorio (Windows). Build independiente del de Android:
// solo incluye los módulos puros de Kotlin y el módulo :desktop:app,
// así que no necesita el Android SDK.
pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = java.net.URI.create("https://jitpack.io") }
    }
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "podium-desktop"

fun shared(path: String) {
    include(path)
    project(path).projectDir = file("..").resolve(path.removePrefix(":").replace(':', '/'))
}

// Las carpetas padre (:core, :sources, :player) viven en la raíz del repo.
listOf(":core", ":sources", ":player", ":feature").forEach { parent ->
    include(parent)
    project(parent).projectDir = file("..").resolve(parent.removePrefix(":"))
}

// Módulos de dominio puros (ADR-012), compartidos tal cual con Android.
shared(":core:model")
shared(":core:common")
shared(":core:lyrics")
shared(":sources:api")
shared(":sources:youtubemusic")
shared(":sources:addon")
shared(":sources:spotify")
shared(":sources:soundcloud")
shared(":player:api")

/** Módulo de escritorio que comparte el código de su gemelo de Android (ver sharedSources). */
fun desktop(path: String) {
    include(path)
    project(path).projectDir = file("modules").resolve(path.removePrefix(":").replace(':', '-'))
}

desktop(":compat")
desktop(":core:interaction")
desktop(":core:designsystem")
desktop(":core:database")
desktop(":player:service")
desktop(":sources:local")
desktop(":feature:settings")
desktop(":feature:online")
desktop(":feature:nowplaying")
desktop(":feature:library")

desktop(":app")
