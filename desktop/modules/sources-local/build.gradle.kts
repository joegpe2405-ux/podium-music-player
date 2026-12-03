plugins { id("podium.jvm.library") }

// Música en este PC: carpetas que el oyente elige (por defecto su carpeta Música), leídas con
// jaudiotagger. Comparte con Android el mapeo a Track (LocalTrackMapper.kt).
kotlin.sourceSets.getByName("main").kotlin.srcDir(rootDir.resolve("../sources/local/src/main/kotlin/app/podium/sources/local/LocalTrackMapper.kt").parentFile)
kotlin.sourceSets.getByName("main").kotlin.exclude("LocalMusicSource.kt")

dependencies {
    api(project(":sources:api"))
    api(project(":compat"))
    implementation("net.jthink:jaudiotagger:3.0.1")
}
