package app.ondara.core.domain.audio

import app.ondara.core.model.AutoEqEntry
import app.ondara.core.model.EqBand
import app.ondara.core.model.EqMode
import app.ondara.core.model.EqProfile
import app.ondara.core.model.FilterType
import java.net.URLDecoder
import java.text.Normalizer

/**
 * Perfiles del proyecto **AutoEq** de Jaakko Pasanen (https://github.com/jaakkopasanen/AutoEq, licencia MIT).
 * Se descargan bajo demanda desde el repositorio público: `results/INDEX.md` y
 * `results/<ruta>/<modelo> ParametricEQ.txt`.
 */
object AutoEq {
    const val BASE_URL = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"
    const val INDEX_URL = BASE_URL + "INDEX.md"
    const val CREDIT = "AutoEq · Jaakko Pasanen (MIT)"

    private val indexLine = Regex("""^- \[(.+?)]\(\./(.+?)\) by (.+?)(?: on .+)?$""")
    private val filterLine = Regex(
        """^Filter\s+\d+:\s+ON\s+(PK|LSC|HSC|LS|HS|LP|HP|LPQ|HPQ)\s+Fc\s+([\d.]+)\s*Hz(?:\s+Gain\s+(-?[\d.]+)\s*dB)?(?:\s+Q\s+([\d.]+))?""",
        RegexOption.IGNORE_CASE,
    )

    /** Lee el índice Markdown. O(n) líneas. */
    fun parseIndex(markdown: String): List<AutoEqEntry> = markdown.lineSequence().mapNotNull { line ->
        val m = indexLine.find(line.trim()) ?: return@mapNotNull null
        AutoEqEntry(model = m.groupValues[1], source = m.groupValues[3], path = m.groupValues[2])
    }.toList()

    /**
     * Busca por modelo sin distinguir mayúsculas ni tildes; todas las palabras de la consulta deben aparecer.
     * Primero los que empiezan por la consulta. O(n · m) con n entradas y m longitud del nombre.
     */
    fun search(entries: List<AutoEqEntry>, query: String, limit: Int = 30): List<AutoEqEntry> {
        val words = normalize(query).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val q = words.joinToString(" ")
        return entries.asSequence()
            .map { it to normalize(it.model) }
            .filter { (_, name) -> words.all { it in name } }
            .sortedWith(compareBy<Pair<AutoEqEntry, String>> { if (it.second.startsWith(q)) 0 else 1 }.thenBy { it.second.length })
            .map { it.first }.take(limit).toList()
    }

    /** URL del archivo paramétrico de [entry]. */
    fun parametricUrl(entry: AutoEqEntry): String {
        val folder = entry.path.trimEnd('/')
        val model = URLDecoder.decode(folder.substringAfterLast('/'), "UTF-8")
        return BASE_URL + folder + "/" + encode("$model ParametricEQ.txt")
    }

    /**
     * Convierte `ParametricEQ.txt` en un perfil paramétrico (máx. 10 bandas). El preamp del archivo se
     * ignora: Ondara calcula el suyo con la curva combinada. O(l) líneas.
     */
    fun parseParametric(text: String, entry: AutoEqEntry): EqProfile {
        val bands = text.lineSequence().mapNotNull { line ->
            val m = filterLine.find(line.trim()) ?: return@mapNotNull null
            val type = when (m.groupValues[1].uppercase()) {
                "PK" -> FilterType.PEAKING
                "LSC", "LS" -> FilterType.LOW_SHELF
                "HSC", "HS" -> FilterType.HIGH_SHELF
                "LP", "LPQ" -> FilterType.LOW_PASS
                else -> FilterType.HIGH_PASS
            }
            EqBand(
                type = type,
                frequencyHz = m.groupValues[2].toFloat(),
                gainDb = m.groupValues[3].toFloatOrNull()?.coerceIn(EqProfile.MIN_DB, EqProfile.MAX_DB) ?: 0f,
                q = m.groupValues[4].toFloatOrNull() ?: 0.707f,
            )
        }.take(EqProfile.MAX_PARAMETRIC_BANDS).toList()
        require(bands.isNotEmpty()) { "El perfil de AutoEq no tiene filtros" }
        return EqProfile(
            id = "autoeq:${entry.source}:${entry.model}",
            name = entry.model,
            mode = EqMode.PARAMETRIC,
            parametric = bands,
            source = "AutoEq · ${entry.source}",
        )
    }

    private fun normalize(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun encode(segment: String) = java.net.URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
}

/** Presets incluidos, con nombres propios de Ondara (ninguna marca registrada ajena). */
object BuiltInPresets {
    private fun graphic(id: String, name: String, vararg db: Float) =
        EqProfile(id = id, name = name, mode = EqMode.GRAPHIC, graphicDb = db.toList(), builtIn = true)

    /** Ganancias en dB para 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k y 16k Hz. */
    val all: List<EqProfile> = listOf(
        graphic(EqProfile.FLAT_ID, "Plano", 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
        graphic("firma", "Firma Ondara", 3f, 2.5f, 1.5f, 0f, -0.5f, 0f, 0.5f, 1.5f, 2f, 2.5f),
        graphic("acustico", "Acústico", 1.5f, 1.5f, 1f, 0.5f, 1f, 1f, 2f, 2.5f, 2f, 1f),
        graphic("voces", "Voces claras", -2f, -1.5f, -1f, 0f, 1.5f, 3f, 3.5f, 2.5f, 1f, 0f),
        graphic("graves", "Graves profundos", 6f, 5f, 3.5f, 1.5f, 0f, 0f, 0f, 0f, 0f, 0f),
        graphic("electronica", "Electrónica", 4.5f, 4f, 1.5f, 0f, -1.5f, 1f, 0.5f, 1.5f, 3.5f, 4f),
        graphic("rock", "Rock", 4f, 3f, 1.5f, 0f, -1f, -0.5f, 1f, 2.5f, 3f, 3.5f),
        graphic("pop", "Pop", -1f, 0f, 1.5f, 3f, 3f, 1.5f, 0f, -0.5f, 0f, 0.5f),
        graphic("jazz", "Jazz", 3f, 2f, 1f, 1.5f, -1f, -1f, 0f, 1f, 2f, 3f),
        graphic("clasica", "Clásica", 3f, 2f, 1.5f, 1f, -0.5f, -0.5f, 0f, 1.5f, 2.5f, 3f),
        graphic("noche", "Noche (bajo volumen)", 5f, 4f, 2.5f, 1f, 0f, 0f, 0.5f, 1.5f, 2.5f, 3f),
        graphic("podcast", "Podcast", -6f, -4f, -1.5f, 0.5f, 2f, 3f, 3f, 1.5f, -1f, -3f),
    )

    val flat: EqProfile get() = all.first()
}
