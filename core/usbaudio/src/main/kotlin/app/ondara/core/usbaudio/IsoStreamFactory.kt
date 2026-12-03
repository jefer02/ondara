package app.ondara.core.usbaudio

/** Crea un motor nuevo para cada apertura de la interfaz de audio. */
fun interface IsoStreamFactory {
    fun create(): IsoStream
}
