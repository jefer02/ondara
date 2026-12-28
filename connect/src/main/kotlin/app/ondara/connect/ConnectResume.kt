package app.ondara.connect

import android.content.Context
import app.ondara.core.connect.protocol.Event
import app.ondara.core.connect.protocol.PublicIds
import app.ondara.core.connect.protocol.cleanDeviceName
import app.ondara.core.domain.PlayerController
import app.ondara.core.model.Song
import app.ondara.core.data.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * «Este teléfono» en el selector (decisión 173): la música vuelve al teléfono como en Spotify. Cola = la actual y lo
 * que viene en la TV (solo ids públicos de YouTube Music; lo de servidores propios no tiene id que el teléfono pueda
 * usar), en la posición que va la TV y sonando o en pausa como allí.
 */
data class TakeBack(val songs: List<Song>, val startIndex: Int, val positionMs: Long, val playing: Boolean) {
    companion object {
        /** `null` si en la TV no suena nada que el teléfono pueda seguir. */
        fun of(state: Event.State?, positionMs: Long): TakeBack? {
            val current = state?.track ?: return null
            val songs = (listOf(current) + state.upcoming).filter { PublicIds.isVideoId(it.id.orEmpty()) }.map { it.toSong() }
            if (songs.isEmpty()) return null
            // Si la actual no es pública se empieza por la siguiente que sí, desde el principio.
            val currentTravels = PublicIds.isVideoId(current.id.orEmpty())
            return TakeBack(
                songs = songs,
                startIndex = 0,
                positionMs = if (currentTravels) positionMs.coerceAtLeast(0) else 0,
                playing = state.playing || state.buffering,
            )
        }
    }
}

/** Resultado de [PhoneConnect.resume]. */
enum class Resume {
    /** La TV sonaba y el teléfono pasa a controlarla, sin transferir nada. */
    ADOPTED,

    /** La TV respondió pero no suena nada (o el teléfono ya está sonando): la música se queda en el teléfono. */
    NOT_PLAYING,

    /** No respondió (apagada, otra red, emparejamiento perdido). */
    UNREACHABLE,

    /** El usuario eligió otra cosa mientras tanto. */
    CANCELLED,
}

/**
 * Reglas para recuperar el control al volver a la app (decisión 178), puras para probarlas sin red.
 * Nunca se transfiere: solo se adopta lo que ya suena en la TV, y nunca si el teléfono está sonando.
 */
object ResumePolicy {
    fun adopt(tv: Event.State, phonePlaying: Boolean): Boolean = !phonePlaying && tv.track != null && (tv.playing || tv.buffering)

    /** Probar al abrir: hay una TV activa recordada, no hay sesión en curso y el teléfono no está sonando. */
    fun shouldTry(state: PhoneConnectState, lastTvId: String?, phonePlaying: Boolean): Boolean =
        lastTvId != null && !phonePlaying && (state is PhoneConnectState.Idle || state.lostSession(lastTvId))

    /** Tras un corte de la sesión con esa TV (no tras un código equivocado o un emparejamiento rechazado). */
    fun PhoneConnectState.lostSession(tvId: String): Boolean = this is PhoneConnectState.Failed && lost && tv.id == tvId

    /** Espera antes del intento [attempt] (0, 1, …) tras un corte: crece hasta [MAX_RETRY_MS]. */
    fun retryDelayMs(attempt: Int): Long = (FIRST_RETRY_MS shl attempt.coerceIn(0, MAX_SHIFT)).coerceAtMost(MAX_RETRY_MS)

    const val FIRST_RETRY_MS = 15_000L
    const val MAX_RETRY_MS = 120_000L
    private const val MAX_SHIFT = 4
}

/**
 * La última TV con la que hubo sesión (su id público y su nombre; nada secreto: el secreto sigue en [PairedTvs]).
 * Se borra cuando el usuario elige el teléfono o se desconecta a propósito.
 */
@Singleton
class LastActiveTv @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs by lazy { context.getSharedPreferences("ondara_connect", Context.MODE_PRIVATE) }

    val id: String? get() = prefs.getString(KEY_ID, null)?.takeIf(PublicIds::isDeviceId)

    fun save(tv: TvDevice) {
        if (!PublicIds.isDeviceId(tv.id)) return
        prefs.edit().putString(KEY_ID, tv.id).putString(KEY_NAME, cleanDeviceName(tv.name, "Televisor")).apply()
    }

    fun clear() = prefs.edit().remove(KEY_ID).remove(KEY_NAME).apply()

    private companion object {
        const val KEY_ID = "last_tv_id"
        const val KEY_NAME = "last_tv_name"
    }
}

/**
 * Recupera el control de la última TV al abrir la app (decisión 178): si NSD la encuentra y allí suena algo, el
 * teléfono se vuelve a conectar sin transferir (adopta lo que suena); si no suena nada, todo sigue en el teléfono.
 * Mientras la app está a la vista y la sesión se cortó, reintenta con esperas crecientes (15 s → 2 min). Con la app en
 * segundo plano no busca ni abre sockets.
 */
@Singleton
class ConnectAutoResume @Inject constructor(
    private val connect: PhoneConnect,
    private val last: LastActiveTv,
    private val player: PlayerController,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private var job: Job? = null

    fun onVisible() {
        if (job?.isActive == true || last.id == null) return
        job = scope.launch { loop() }
    }

    fun onHidden() {
        job?.cancel()
        job = null
    }

    private suspend fun loop() {
        var attempt = 0
        while (true) {
            // Espera a que no haya sesión (o a que la sesión con esa TV se haya cortado).
            val state = connect.state.first { it is PhoneConnectState.Idle || it is PhoneConnectState.Failed }
            val tvId = last.id ?: return
            val playing = player.state.value.isPlayingOrBuffering
            if (!ResumePolicy.shouldTry(state, tvId, playing)) return
            val outcome = find(tvId)?.let { connect.resume(connect.device(it)) } ?: Resume.UNREACHABLE
            when (outcome) {
                Resume.ADOPTED -> {
                    attempt = 0
                    // Hasta que esta sesión termine; si fue un corte, la vuelta del bucle reintenta.
                    connect.state.first { it !is PhoneConnectState.Connected && it !is PhoneConnectState.Connecting }
                }
                Resume.NOT_PLAYING, Resume.CANCELLED -> return
                Resume.UNREACHABLE -> {
                    // Al abrir se prueba una vez; tras un corte, con esperas crecientes mientras la app esté a la vista.
                    if (!with(ResumePolicy) { connect.state.value.lostSession(tvId) }) return
                    delay(ResumePolicy.retryDelayMs(attempt++))
                }
            }
        }
    }

    /** Busca la TV en la red unos segundos (la misma búsqueda que el selector; se suelta al terminar). */
    private suspend fun find(tvId: String): FoundTv? {
        connect.acquireDiscovery()
        return try {
            withTimeoutOrNull(FIND_TIMEOUT_MS) { connect.found.map { list -> list.firstOrNull { it.id == tvId } }.filterNotNull().first() }
        } finally {
            connect.releaseDiscovery()
        }
    }

    private companion object {
        const val FIND_TIMEOUT_MS = 8_000L
    }
}
