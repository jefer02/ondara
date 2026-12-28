// Ondara Connect para Android, común al teléfono y a la TV: descubrimiento NSD/mDNS (`_ondara._tcp`), identidad del
// aparato, secretos de emparejamiento en el SecretStore cifrado y la sesión del teléfono como mando del televisor.
// La lógica del protocolo vive en :core:connect (JVM pura, probada con JUnit).
plugins {
    id("ondara.android.library")
    id("ondara.hilt")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":core:connect"))
    implementation(project(":core:model"))
    implementation(project(":core:domain"))
    implementation(project(":core:data"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
}
