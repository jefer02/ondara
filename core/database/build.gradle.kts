plugins {
    id("ondara.android.library")
    id("ondara.hilt")
}

android {
    // Los esquemas exportados sirven de assets a MigrationTestHelper en las pruebas de migración.
    sourceSets["test"].assets.srcDir("$projectDir/schemas")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(project(":core:model"))
    api(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    // Solo pruebas: MigrationTestHelper comprueba la migración 5 → 6 contra los esquemas exportados.
    testImplementation(libs.room.testing)
    testImplementation(libs.robolectric)
}
