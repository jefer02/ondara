package app.ondara.tv.accounts

import android.content.Context
import androidx.core.content.edit
import app.ondara.core.data.ApplicationScope
import app.ondara.core.domain.AccountRepository
import app.ondara.core.domain.SyncRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Lo que pasa con las cuentas de este televisor fuera de cualquier pantalla (vive lo que vive la app, también cuando
 * WorkManager la despierta para sincronizar):
 * - programa la re-sincronización periódica de 12 h cuando hay alguna cuenta, como el teléfono;
 * - recuerda cuándo terminó bien la última sincronización (preferencias normales: es una fecha, no un secreto);
 * - avisa a Inicio cuando cambia la cuenta ([changed]) o termina una sincronización ([synced]).
 *
 * Las cookies y tokens nunca pasan por aquí: los guarda cifrados `AccountRepository` (Keystore de este televisor).
 */
@Singleton
class TvAccountSession @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accounts: AccountRepository,
    private val sync: SyncRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val _lastSyncAt = MutableStateFlow(0L)
    private val _changed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val _synced = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Fin de la última sincronización sin errores (`System.currentTimeMillis`), o 0 si nunca hubo una. */
    val lastSyncAt: StateFlow<Long> = _lastSyncAt.asStateFlow()

    /** Se inició sesión, se cambió de cuenta o se cerró: el Inicio se recarga a la fuerza. */
    val changed: SharedFlow<Unit> = _changed.asSharedFlow()

    /** Terminó una sincronización (con o sin errores). */
    val synced: SharedFlow<Unit> = _synced.asSharedFlow()

    /** Se llama una vez desde `TvApp.onCreate`. */
    fun start() {
        scope.launch(Dispatchers.IO) { _lastSyncAt.value = prefs.getLong(LAST_SYNC, 0L) }
        // Solo se programa al haber cuentas: las cuentas se leen del Keystore un instante después de arrancar y el
        // primer valor es «sin cuentas». Cancelar ahí y volver a programar reiniciaría el plazo de 12 h en cada
        // arranque y la sincronización periódica no llegaría nunca. Se cancela al cerrar la última sesión.
        scope.launch {
            accounts.accounts.map { it.anyConnected }.distinctUntilChanged().filter { it }.collect { sync.schedulePeriodic() }
        }
        scope.launch {
            var wasRunning = false
            sync.progress.collect { progress ->
                if (wasRunning && !progress.running) {
                    if (progress.error == null) record(System.currentTimeMillis())
                    _synced.tryEmit(Unit)
                }
                wasRunning = progress.running
            }
        }
    }

    /**
     * Tras iniciar sesión, cambiar de cuenta o cerrar una sesión. Programa (o, si ya no queda ninguna cuenta, cancela)
     * la sincronización periódica y, con [syncNow], encola una ahora mismo.
     */
    fun accountChanged(syncNow: Boolean) {
        sync.schedulePeriodic()
        if (syncNow) sync.syncNow()
        if (!accounts.accounts.value.anyConnected) record(0L)
        _changed.tryEmit(Unit)
    }

    private fun record(at: Long) {
        _lastSyncAt.value = at
        scope.launch(Dispatchers.IO) { prefs.edit { putLong(LAST_SYNC, at) } }
    }

    private companion object {
        const val PREFS = "tv_accounts"
        const val LAST_SYNC = "last_sync_at"
    }
}
