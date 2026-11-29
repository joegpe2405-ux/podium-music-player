plugins {
    id("podium.desktop.compose")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room3)
}

// La misma base de datos (Room 3 sobre SQLite incluido, con FTS5) y el mismo esquema que en Android.
sharedSources("core/database")

room3 {
    schemaDirectory(rootDir.resolve("../core/database/schemas").path)
}

dependencies {
    api(project(":compat"))
    api(project(":player:api"))
    implementation(libs.room3.runtime)
    implementation(libs.sqlite.bundled.jvm)
    implementation(libs.kotlinx.serialization.json)
    add("ksp", libs.room3.compiler)
}
