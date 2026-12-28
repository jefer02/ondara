package app.ondara

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Novedades de la app del teléfono (la lógica del actualizador se prueba en `:core:update`). */
class WhatsNewTest {
    @Test fun whatsNewShowsOnlyVersionsAfterTheLastSeen() {
        assertEquals(listOf("0.3.11"), pendingNotes(3010, 3011).map { it.version })
        assertEquals(listOf("0.3.11", "0.3.10"), pendingNotes(3009, 3011).map { it.version })
        assertEquals(emptyList<String>(), pendingNotes(3011, 3011).map { it.version })
    }

    @Test fun newestReleaseNotesMatchTheAppVersion() {
        assertEquals(BuildConfig.VERSION_NAME.substringBefore('-'), RELEASE_NOTES.first().version)
    }
}
