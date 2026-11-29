import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

/**
 * Módulo Compose de escritorio. Comparte el código fuente de su gemelo de Android
 * (ver [sharedSources]) y añade aquí solo lo que en Android usa APIs de la plataforma.
 */
class DesktopComposeConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.jvm")
        pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
        pluginManager.apply("org.jetbrains.compose")
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = PODIUM_JAVA
            targetCompatibility = PODIUM_JAVA
        }
        configureKotlinCompilation()
        dependencies {
            add("implementation", libs.lib("kotlinx-coroutines-core"))
            add("implementation", "org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
            add("api", "org.jetbrains.compose.runtime:runtime:$COMPOSE")
            add("api", "org.jetbrains.compose.foundation:foundation:$COMPOSE")
            add("api", "org.jetbrains.compose.ui:ui:$COMPOSE")
            add("api", "org.jetbrains.compose.animation:animation:$COMPOSE")
            add("api", "org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:$LIFECYCLE")
            add("testImplementation", libs.lib("junit"))
            add("testImplementation", libs.lib("kotlin-test"))
            add("testImplementation", libs.lib("kotlinx-coroutines-test"))
        }
    }
}

const val COMPOSE = "1.12.2"
const val LIFECYCLE = "2.11.0"

/**
 * Compila el código de un módulo de Android (p. ej. "core/designsystem") tal cual, salvo los
 * archivos de [excludes] (rutas relativas a src/main/kotlin, o patrones Ant), que el módulo de
 * escritorio sustituye en su propio src/main/kotlin. Sus recursos de res/ van al classpath.
 */
fun Project.sharedSources(module: String, vararg excludes: String) {
    val shared = rootDir.resolve("..").resolve(module).resolve("src/main")
    extensions.getByType<KotlinJvmProjectExtension>().sourceSets.getByName("main").apply {
        kotlin.srcDir(shared.resolve("kotlin"))
        // Los archivos *.android.kt del módulo compartido son solo de Android.
        kotlin.exclude("**/*.android.kt", *excludes)
        resources.srcDir(shared.resolve("res"))
    }
}

/**
 * Genera la clase `R` de Android para [namespace] a partir de las carpetas de res/ del módulo
 * compartido: cada recurso recibe un id entero, y los de `font/` se registran para que
 * `Font(R.font.x)` funcione en escritorio (ver compat, AndroidResourceFont.kt).
 */
fun Project.androidR(module: String, namespace: String) {
    val res = rootDir.resolve("..").resolve(module).resolve("src/main/res")
    val out = layout.buildDirectory.dir("generated/androidR")
    val task = tasks.register("generateAndroidR") {
        inputs.dir(res)
        outputs.dir(out)
        doLast {
            val dir = out.get().asFile.resolve(namespace.replace('.', '/'))
            dir.mkdirs()
            var next = (namespace.hashCode() and 0x00FF0000) or 0x7F000000
            val body = StringBuilder()
            body.append("package $namespace\n\n// Generado por androidR() del build de escritorio. No editar.\n")
            body.append("object R {\n")
            res.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }.forEach { type ->
                val files = type.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }
                body.append("    object ${type.name} {\n")
                val ids = files.map { f -> Triple(f.nameWithoutExtension, next++, "${type.name}/${f.name}") }
                ids.forEach { (name, id, _) -> body.append("        @JvmField val $name: Int = $id\n") }
                if (type.name == "font") {
                    body.append("        init {\n")
                    ids.forEach { (_, id, path) -> body.append("            androidx.compose.ui.text.font.registerFontResource($id, \"$path\")\n") }
                    body.append("        }\n")
                }
                body.append("    }\n")
            }
            body.append("}\n")
            dir.resolve("R.kt").writeText(body.toString())
        }
    }
    extensions.getByType<KotlinJvmProjectExtension>().sourceSets.getByName("main").kotlin.srcDir(task.map { out.get() })
}
