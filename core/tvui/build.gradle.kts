// Componentes de Ondara TV: foco a distancia, tarjetas, filas, barra lateral y estados. Compose Foundation con los
// tokens de Ondara; sin Material 3 (AGENT.md, decisión 6).
plugins {
    id("ondara.android.compose")
    alias(libs.plugins.roborazzi)
}

dependencies {
    api(project(":core:ui"))
    api(project(":core:designsystem"))
    api(project(":core:model"))
    implementation(project(":core:domain"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.activity.compose)

    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
