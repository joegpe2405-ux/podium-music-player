plugins { id("podium.desktop.compose") }

sharedSources(
    "core/designsystem",
    "app/podium/core/designsystem/orb/Orb.kt",
)
androidR("core/designsystem", "app.podium.core.designsystem")

dependencies {
    api(project(":compat"))
    api(project(":core:interaction"))
    implementation(libs.backdrop)
    implementation(libs.kyant.shapes)
}
