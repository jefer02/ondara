pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\..*") } }
    }
}

rootProject.name = "Ondara"

include(":app")
include(
    ":core:model", ":core:domain", ":core:data", ":core:database", ":core:datastore",
    ":core:network", ":core:designsystem", ":core:ui", ":core:usbaudio", ":core:usbdriver", ":core:dsp",
)
include(":source:innertube", ":source:resolver", ":source:lyrics", ":source:canvas", ":source:spotify", ":source:servers")
include(":playback")
include(
    ":feature:home", ":feature:search", ":feature:library", ":feature:player",
    ":feature:album", ":feature:artist", ":feature:playlist", ":feature:lyrics",
    ":feature:settings", ":feature:themes", ":feature:news", ":feature:radio", ":feature:account",
)
include(":benchmark")
// Ondara TV (Android TV, Google TV y Fire TV con Fire OS).
include(":tv", ":core:tvui")
// Actualizador común: el teléfono descarga Ondara-<versión>.apk y la TV Ondara-TV-<versión>.apk del mismo release.
include(":core:update")
// Ondara Connect: el teléfono controla el televisor (docs/connect/PROTOCOLO.md).
include(":core:connect", ":connect", ":feature:connect")
