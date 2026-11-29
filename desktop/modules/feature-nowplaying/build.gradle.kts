plugins { id("podium.desktop.compose") }

sharedSources("feature/nowplaying")

dependencies {
    api(project(":core:designsystem"))
    api(project(":core:interaction"))
    api(project(":player:api"))
    api(project(":core:lyrics"))
    api(project(":sources:api"))
}
