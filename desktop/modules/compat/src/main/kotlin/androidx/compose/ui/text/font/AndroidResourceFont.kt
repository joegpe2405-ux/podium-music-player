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

// Compose's own common `Font(resId, weight, style, loadingStrategy)` exists on desktop too but can't
// load anything there. These exact overloads use no default arguments, so Kotlin picks them over it
// for the calls Podium makes (`Font(R.font.x)`, `Font(R.font.x, weight)`, `Font(R.font.x, weight, style)`).
fun Font(resId: Int): Font = Font(resId, FontWeight.Normal, FontStyle.Normal, FontLoadingStrategy.Blocking, FontVariation.Settings(FontWeight.Normal, FontStyle.Normal))

fun Font(resId: Int, weight: FontWeight): Font =
    Font(resId, weight, FontStyle.Normal, FontLoadingStrategy.Blocking, FontVariation.Settings(weight, FontStyle.Normal))

fun Font(resId: Int, weight: FontWeight, style: FontStyle): Font =
    Font(resId, weight, style, FontLoadingStrategy.Blocking, FontVariation.Settings(weight, style))
