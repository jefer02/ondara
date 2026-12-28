// Ondara TV: Android TV, Google TV y Fire TV con Fire OS. No depende de `:app`: comparte catálogo, datos, reproductor
// y resolvedor por los módulos comunes. Misma versión y misma clave de firma que el teléfono.
import java.util.Properties

plugins {
    id("ondara.android.application")
    id("ondara.hilt")
    alias(libs.plugins.roborazzi)
}

val releaseVersion = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}
val signingPropertiesFile = providers.environmentVariable("ONDARA_SIGNING_PROPERTIES")
    .orElse("${System.getProperty("user.home")}/.config/ondara/signing/signing.properties")
val releaseSigning = Properties().apply {
    val source = file(signingPropertiesFile.get())
    if (source.exists()) source.inputStream().use { load(it) }
}

android {
    namespace = "app.ondara.tv"
    defaultConfig {
        applicationId = "app.ondara.tv"
        versionCode = releaseVersion.getProperty("versionCode").toInt()
        versionName = releaseVersion.getProperty("versionName")
    }
    signingConfigs {
        create("release") {
            if (releaseSigning.isNotEmpty()) {
                storeFile = file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
    }
    buildFeatures { buildConfig = true }
    buildTypes {
        // Igual que el teléfono: el APK de prueba no es depurable para medir la fluidez real (perfil base aplicado).
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-prueba"
            isDebuggable = providers.gradleProperty("ondara.debuggable").orNull.toBoolean()
            isJniDebuggable = isDebuggable
            buildConfigField("boolean", "CHECK_UPDATES", "false")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
            // Solo el APK publicado busca actualizaciones al abrir: los demás van firmados con otra clave.
            buildConfigField("boolean", "CHECK_UPDATES", "true")
        }
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
            buildConfigField("boolean", "CHECK_UPDATES", "false")
        }
    }
    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/INDEX.LIST", "META-INF/*.kotlin_module")
        }
        // Páginas de 16 KB: las .so van sin comprimir y alineadas dentro del APK (se comprueba en tv/check-native.sh).
        jniLibs { useLegacyPackaging = false }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:domain"))
    implementation(project(":core:data"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":core:network"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:update"))
    implementation(project(":core:connect"))
    implementation(project(":connect"))
    implementation(project(":core:ui"))
    implementation(project(":core:tvui"))
    implementation(project(":source:innertube"))
    implementation(project(":source:resolver"))
    implementation(project(":playback"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.metrics.performance)
    implementation(libs.androidx.work.runtime)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.hilt.work)
    ksp(libs.hilt.androidx.compiler)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)

    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
