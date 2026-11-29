import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("podium.desktop.compose")
    alias(libs.plugins.kotlin.serialization)
}

// La app de Android, compilada para escritorio: PodiumApp (la carcasa del dispositivo y la
// navegación), sus pantallas y servicios compartidos tal cual. Lo que en Android depende del
// sistema (Activity, WebView, Keystore, MediaStore, batería, notificaciones) tiene aquí su
// versión de escritorio en src/main/kotlin con el mismo nombre de clase.
sharedSources(
    "app",
    "app/podium/MainActivity.kt",
    "app/podium/PodiumApplication.kt",
    "app/podium/AppGraph.kt",
    // Android only; their Windows versions are the *.desktop.kt files here.
    "app/podium/WebSignInActivity.kt",
    "app/podium/AndroidScriptEngine.kt",
    "app/podium/HiddenOriginPage.kt",
    "app/podium/AppOnlineServiceSettings.kt",
    "app/podium/BatteryMonitor.kt",
    "app/podium/DeviceSounds.kt",
    "app/podium/SourceCredentials.kt",
    "app/podium/StandardText.kt",
    "app/podium/PermissionAsks.kt",
    "app/podium/RetiredSources.kt",
    "app/podium/LegacyFavorites.kt",
    "app/podium/update/UpdateInstaller.kt",
    "app/podium/stickers/SubjectCutter.kt",
)

dependencies {
    implementation(project(":compat"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:interaction"))
    implementation(project(":core:database"))
    implementation(project(":core:lyrics"))
    implementation(project(":sources:api"))
    implementation(project(":sources:local"))
    implementation(project(":sources:youtubemusic"))
    implementation(project(":sources:addon"))
    implementation(project(":player:api"))
    implementation(project(":player:service"))
    implementation(project(":feature:library"))
    implementation(project(":feature:online"))
    implementation(project(":feature:nowplaying"))
    implementation(project(":feature:settings"))
    implementation(libs.kotlinx.serialization.json)
    implementation("org.jetbrains.androidx.navigation3:navigation3-ui:1.2.0")
    implementation(compose.desktop.currentOs)
}

compose.desktop {
    application {
        mainClass = "app.podium.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Podium"
            packageVersion = "0.1.4"
            description = "Podium: el reproductor de la rueda, para Windows"
            vendor = "Podium"
            licenseFile.set(rootDir.resolve("../LICENSE"))
            windows {
                menu = true
                shortcut = true
                dirChooser = true
                perUserInstall = true
                menuGroup = "Podium"
                iconFile.set(project.file("icons/podium.ico"))
                upgradeUuid = "6f1c2a52-4b7e-4c55-9a5e-3a0f2d6c8e11"
            }
        }
    }
}
