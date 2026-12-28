// Ondara Connect, parte pura (JVM): protocolo versionado, validación, emparejamiento SPAKE2 sobre P-256, sesión
// AES-256-GCM y WebSocket (RFC 6455) escrito a mano, servidor (TV) y cliente (teléfono). Sin Android y sin
// dependencias nuevas: solo la JDK y kotlinx.serialization (ya en el proyecto). Ver docs/connect/PROTOCOLO.md.
plugins {
    id("ondara.jvm.library")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
}
