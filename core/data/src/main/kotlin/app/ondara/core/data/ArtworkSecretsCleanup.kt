package app.ondara.core.data

import android.content.Context
import androidx.core.content.edit
import androidx.room.withTransaction
import app.ondara.core.database.ArtworkDao
import app.ondara.core.database.KeyedText
import app.ondara.core.database.OndaraDatabase
import app.ondara.core.domain.provider.ServerRepository
import app.ondara.core.model.ArtworkRef
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Quita las credenciales de Subsonic de las portadas guardadas por versiones anteriores (canciones, listas, caché de
 * páginas, fijados, guardados y recientes): las convierte en `ondara-cover://` o, si su servidor ya no está, deja solo
 * los parámetros públicos. Reescribe texto, nunca borra filas. Se ejecuta una vez por instalación. O(f·l) para f filas
 * afectadas de longitud l.
 */
@Singleton
class ArtworkSecretsCleanup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: OndaraDatabase,
    private val dao: ArtworkDao,
    private val servers: ServerRepository,
) {
    suspend fun runOnce() {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(DONE, false)) return
        run()
        prefs.edit { putBoolean(DONE, true) }
    }

    /** Reescribe todas las filas afectadas en una transacción. Devuelve cuántas cambió. */
    suspend fun run(): Int {
        servers.awaitLoaded()
        val owners = servers.artworkOwners()
        var changed = 0
        suspend fun column(rows: List<KeyedText>, write: suspend (String, String?) -> Unit) = rows.forEach { row ->
            val clean = ArtworkRef.sanitize(row.text, owners, provider = providerOf(row.key))
            if (clean != row.text) { write(row.key, clean); changed++ }
        }
        suspend fun json(rows: List<KeyedText>, write: suspend (String, String) -> Unit) = rows.forEach { row ->
            val text = row.text ?: return@forEach
            val clean = ArtworkRef.sanitizeText(text, owners)
            if (clean != text) { write(row.key, clean); changed++ }
        }
        database.withTransaction {
            column(dao.songs(), dao::setSong)
            column(dao.playlists(), dao::setPlaylist)
            json(dao.pages(), dao::setPage)
            json(dao.pins(), dao::setPin)
            json(dao.saved(), dao::setSaved)
            json(dao.recent(), dao::setRecent)
            json(dao.recentSearches(), dao::setRecentSearch)
        }
        return changed
    }

    private companion object {
        const val PREFS = "ondara_migrations"
        const val DONE = "artwork_refs_v1"
    }
}

/** Proveedor dueño de un id prefijado (`srv.<id>:<id local>`), o `null`. O(l). */
internal fun providerOf(id: String): String? = id.takeIf { it.startsWith("srv.") && ':' in it }?.substringBefore(':')
