// Convenciones del build de escritorio. A diferencia de ../../build-logic,
// no depende del Android Gradle Plugin.
plugins {
    `kotlin-dsl`
}

dependencies {
    compileOnly(libs.kotlin.gradle.plugin)
    compileOnly(libs.compose.compiler.gradle.plugin)
    compileOnly("org.jetbrains.compose:compose-gradle-plugin:1.12.2")
}

gradlePlugin {
    plugins {
        register("jvmLibrary") {
            id = "podium.jvm.library"
            implementationClass = "JvmLibraryConventionPlugin"
        }
        register("desktopCompose") {
            id = "podium.desktop.compose"
            implementationClass = "DesktopComposeConventionPlugin"
        }
    }
}
