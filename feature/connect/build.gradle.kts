// Ondara Connect en el teléfono: lista de televisores, código de emparejamiento y mando (portada, progreso, controles,
// volumen y texto para Buscar en la TV). Además de :core:*, usa :connect (descubrimiento y sesión), que es común con
// la TV y no tiene interfaz.
plugins {
    id("ondara.android.feature")
}

dependencies {
    implementation(project(":connect"))
    implementation(project(":core:connect"))
}
