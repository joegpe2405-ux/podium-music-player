plugins { id("podium.desktop.compose") }

sharedSources("feature/online")

dependencies {
    api(project(":core:designsystem"))
    api(project(":core:interaction"))
    api(project(":player:api"))
    api(project(":sources:api"))
}
