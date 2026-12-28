package app.ondara.core.ui

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Abre el selector de dispositivos de Ondara Connect (este teléfono, Bluetooth y televisores con Ondara TV). La app lo
 * provee; si es `null` (pruebas, vistas previas) el mini-reproductor no muestra el botón y el reproductor abre el
 * selector de salida de audio del sistema, como antes.
 */
val LocalOpenDevices = staticCompositionLocalOf<(() -> Unit)?> { null }
