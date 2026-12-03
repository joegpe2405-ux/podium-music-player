plugins { id("podium.desktop.compose") }

// El reproductor de Podium en PC: la misma cola (QueueManager) y el mismo resolvedor de fuentes
// que en Android, con libVLC (vlcj) en lugar de ExoPlayer/Media3. Requiere VLC 3 (libvlc), que el
// instalador de Windows incluye.
dependencies {
    api(project(":player:api"))
    api(project(":compat"))
    implementation("uk.co.caprica:vlcj:4.12.1")
}
