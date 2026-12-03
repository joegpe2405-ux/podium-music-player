plugins { id("podium.desktop.compose") }

sharedSources("feature/settings")

dependencies {
    api(project(":core:designsystem"))
    api(project(":core:interaction"))
    api(project(":sources:api"))
    api(project(":player:api"))
}
