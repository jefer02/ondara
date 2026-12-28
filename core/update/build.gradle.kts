plugins {
    id("ondara.android.library")
    alias(libs.plugins.kotlin.serialization)
}

// Actualizador común al teléfono y a la TV: consulta el último release de GitHub, descarga el APK de cada app
// (Ondara-<versión>.apk / Ondara-TV-<versión>.apk), comprueba su SHA-256 y abre el instalador del sistema.
dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.androidx.core.ktx)
}
