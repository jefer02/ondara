package app.ondara.core.ui

/**
 * Dual-Kawase de tres niveles sobre una miniatura ARGB. Baja con cuatro muestras diagonales y
 * reconstruye cada nivel con ocho muestras (peso doble en las diagonales). El centro de cada
 * píxel se proyecta sobre el nivel de origen y los bordes se extienden. Tiempo y espacio O(p)
 * para p píxeles: cada nivel visita una fracción geométricamente menor de la imagen.
 */
internal fun dualKawase(pixels: IntArray, width: Int, height: Int): IntArray {
    fun filter(src: IntArray, w: Int, h: Int, depth: Int): IntArray {
        if (depth == 0 || w == 1 && h == 1) return src
        val halfW = (w + 1) / 2
        val halfH = (h + 1) / 2
        val small = resample(src, w, h, halfW, halfH, DOWN)
        return resample(filter(small, halfW, halfH, depth - 1), halfW, halfH, w, h, UP)
    }
    return filter(pixels, width, height, 3)
}

private data class Tap(val x: Int, val y: Int, val weight: Int = 1)
private val DOWN = arrayOf(Tap(-1, -1), Tap(1, -1), Tap(-1, 1), Tap(1, 1))
private val UP = arrayOf(
    Tap(-2, 0), Tap(0, -2), Tap(2, 0), Tap(0, 2),
    Tap(-1, -1, 2), Tap(1, -1, 2), Tap(-1, 1, 2), Tap(1, 1, 2),
)

private fun resample(src: IntArray, w: Int, h: Int, outW: Int, outH: Int, taps: Array<Tap>): IntArray {
    val total = taps.sumOf { it.weight }
    return IntArray(outW * outH) { index ->
        val x = index % outW
        val y = index / outW
        var alpha = total / 2
        var red = total / 2
        var green = total / 2
        var blue = total / 2
        for (tap in taps) {
            // Desplazamientos en medios texeles; la división trunca hacia el borde en el extremo izquierdo.
            val sx = (((2 * x + 1) * w + tap.x * outW) / (2 * outW)).coerceIn(0, w - 1)
            val sy = (((2 * y + 1) * h + tap.y * outH) / (2 * outH)).coerceIn(0, h - 1)
            val color = src[sy * w + sx]
            alpha += (color ushr 24) * tap.weight
            red += ((color ushr 16) and 255) * tap.weight
            green += ((color ushr 8) and 255) * tap.weight
            blue += (color and 255) * tap.weight
        }
        ((alpha / total) shl 24) or ((red / total) shl 16) or ((green / total) shl 8) or (blue / total)
    }
}
