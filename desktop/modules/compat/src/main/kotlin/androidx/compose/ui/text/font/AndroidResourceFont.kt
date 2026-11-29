package androidx.compose.ui.text.font

// Desktop version of Compose's Android-only `Font(resId: Int, ...)`. Each module's generated
// `R.font` registers its ids here with the classpath path of the font (see PodiumFontResources).

private val paths = java.util.concurrent.ConcurrentHashMap<Int, String>()

/** Registers a generated font id with its classpath resource (`font/inter.ttf`). */
fun registerFontResource(id: Int, path: String) {
    paths[id] = path
}

fun Font(
    resId: Int,
    weight: FontWeight = FontWeight.Normal,
    style: FontStyle = FontStyle.Normal,
    loadingStrategy: FontLoadingStrategy = FontLoadingStrategy.Blocking,
    variationSettings: FontVariation.Settings = FontVariation.Settings(weight, style),
): Font {
    val path = paths[resId] ?: error("Unknown font resource $resId")
    return androidx.compose.ui.text.platform.Font(path, weight, style, variationSettings)
}
