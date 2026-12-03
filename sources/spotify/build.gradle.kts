plugins {
    alias(libs.plugins.podium.jvm.library)
    alias(libs.plugins.kotlin.serialization)
}

// Spotify as an ONLINE source (D-113). Pure JVM: the Web API over HttpURLConnection, the
// listener's own app (Client ID) signed in with PKCE, and playback through librespot (MIT), run
// as a separate program whose PCM Podium serves to its own player.
dependencies {
    api(project(":sources:api"))
    implementation(libs.kotlinx.serialization.json)

    testImplementation(testFixtures(project(":sources:api")))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}
