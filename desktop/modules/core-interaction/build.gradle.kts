plugins { id("podium.desktop.compose") }

// Todo salvo Haptics.kt (vibrador de Android): en PC el motor solo conserva el clic audible.
sharedSources("core/interaction", "app/podium/core/interaction/Haptics.kt")
