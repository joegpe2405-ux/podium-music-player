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
    // Reading the listener's Firefox session for one-click sign-in (D-112).
    implementation(libs.sqlite.bundled.jvm)
    // The title bar's colour on Windows (D-112); the same JNA vlcj already brings.
    implementation("net.java.dev.jna:jna-jpms:5.16.0")
    implementation(project(":core:lyrics"))
    implementation(project(":sources:api"))
    implementation(project(":sources:local"))
    implementation(project(":sources:youtubemusic"))
    implementation(project(":sources:addon"))
    implementation(project(":sources:spotify"))
    implementation(project(":sources:soundcloud"))
    implementation(project(":player:api"))
    implementation(project(":player:service"))
    implementation(project(":feature:library"))
    implementation(project(":feature:online"))
    implementation(project(":feature:nowplaying"))
    implementation(project(":feature:settings"))
    implementation(libs.kotlinx.serialization.json)
    implementation("org.jetbrains.androidx.navigation3:navigation3-ui:1.2.0")
    implementation(compose.desktop.currentOs)
    // GraalJS: the online source's challenge solver runs in it (see DesktopScriptEngine).
    implementation("org.graalvm.polyglot:polyglot:24.2.1")
    implementation("org.graalvm.polyglot:js-community:24.2.1")
}

compose.desktop {
    application {
        mainClass = "app.podium.desktop.MainKt"
        // The JDK's HttpURLConnection drops an "Origin" header unless told not to, and YouTube Music only
        // takes a signed-in request that names its origin: without this every sign-in is refused.
        jvmArgs += listOf("-Xmx768m", "-XX:+UseG1GC", "-XX:MaxGCPauseMillis=8", "-Dfile.encoding=UTF-8", "-Dsun.net.http.allowRestrictedHeaders=true")
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            // resources/windows/vlc: libVLC, put there by CI (see .github/workflows/desktop-windows.yml).
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            // GraalJS and SQLite need modules jlink can't see from the bytecode; take the whole JDK.
            includeAllModules = true
            // The owner's name for this build (D-117). The data folder stays %APPDATA%\\Podium and the
            // upgrade code stays the same, so it installs over Podium and keeps its sign-ins and settings.
            packageName = "pluggereproducer.yy"
            packageVersion = "0.1.20"
            description = "pluggereproducer.yy: YouTube Music, Spotify y SoundCloud en una app (basado en Podium, GPL-3.0)"
            vendor = "Podium"
            licenseFile.set(rootDir.resolve("../LICENSE"))
            windows {
                menu = true
                shortcut = true
                dirChooser = true
                perUserInstall = true
                menuGroup = "pluggereproducer.yy"
                iconFile.set(project.file("icons/podium.ico"))
                upgradeUuid = "6f1c2a52-4b7e-4c55-9a5e-3a0f2d6c8e11"
            }
        }
    }
}
