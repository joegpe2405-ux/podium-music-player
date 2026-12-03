plugins {
    alias(libs.plugins.podium.jvm.library)
    alias(libs.plugins.kotlin.serialization)
}

// SoundCloud as an ONLINE source (D-114): the web app's own API (api-v2), its public client id read
// from soundcloud.com as yt-dlp does, and the listener's session from their browser.
dependencies {
    api(project(":sources:api"))
    implementation(libs.kotlinx.serialization.json)

    testImplementation(testFixtures(project(":sources:api")))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}
