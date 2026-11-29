package android.os

/**
 * Desktop answers as a current Android: Compose for desktop (Skia) has every effect those
 * version checks guard (render effects, blur, runtime shaders).
 */
object Build {
    object VERSION {
        @JvmField val SDK_INT: Int = 36
    }

    object VERSION_CODES {
        const val Q = 29
        const val R = 30
        const val S = 31
        const val S_V2 = 32
        const val TIRAMISU = 33
        const val UPSIDE_DOWN_CAKE = 34
        const val VANILLA_ICE_CREAM = 35
        const val BAKLAVA = 36
    }

    @JvmField val MANUFACTURER: String = System.getProperty("os.name") ?: "PC"
    @JvmField val MODEL: String = "Desktop"
}
