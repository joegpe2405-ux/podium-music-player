plugins { id("podium.desktop.compose") }

// Capa de compatibilidad: las pocas APIs de Android que el código compartido usa de forma trivial
// (relojes, versión del sistema, logs, mapas de bits ARGB), reimplementadas sobre la JVM y Skia,
// para que ese código compile en escritorio sin cambios. Lo que no es trivial se sustituye por
// archivos *.desktop.kt en cada módulo, nunca aquí.

dependencies {
    // org.json, which Android ships built in; shared code reads and writes small files with it.
    api("org.json:json:20240303")
}
