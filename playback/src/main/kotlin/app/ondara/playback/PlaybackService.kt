package app.ondara.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.core.content.IntentCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.CacheBitmapLoader
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.RemotePlayback
import app.ondara.core.domain.provider.ServerRepository
import app.ondara.playback.audio.CoverBitmapLoader
import app.ondara.playback.audio.DacSessionVolume
import app.ondara.playback.audio.DacVolumePlayer
import app.ondara.core.model.Song
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import javax.inject.Inject

/**
 * Servicio de reproducción en segundo plano. Publica una `MediaLibrarySession` sobre el reproductor
 * compartido: de ahí salen la notificación, los controles de la pantalla de bloqueo, los botones de
 * auriculares y el árbol de navegación de Android Auto (favoritos, historial y playlists).
 */
@OptIn(UnstableApi::class)
@AndroidEntryPoint
class PlaybackService : MediaLibraryService() {
    @Inject lateinit var controller: PlayerControllerImpl

    @Inject lateinit var library: LibraryRepository

    @Inject lateinit var factory: PlayerFactory

    @Inject lateinit var routes: app.ondara.playback.audio.AudioRouteMonitorImpl

    @Inject lateinit var servers: ServerRepository

    /** Ondara Connect en el teléfono (ausente en la TV): la sesión muestra y controla el televisor conectado. */
    @Inject lateinit var remote: java.util.Optional<RemotePlayback>

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaLibrarySession? = null
    private var wrapperScope: CoroutineScope? = null
    private val mediaButtons = HeadsetMediaButtons(
        playPause = { controller.togglePlayPause() },
        next = { controller.next() },
        previous = { controller.previous() },
        play = { controller.setPlaying(true) },
        pause = { controller.setPlaying(false) },
    )

    override fun onCreate() {
        super.onCreate()
        factory.network.start()
        controller.onPlaybackServiceCreated()
        // Teclas de volumen y barra del sistema → DAC mientras el driver propio lo tiene (DacVolumePlayer).
        val volumeStates = combine(routes.dacVolume.state, routes.usbDirect) { volume, direct ->
            DacSessionVolume.from(volume, direct.claimed)
        }
        fun withDac(player: Player): DacVolumePlayer {
            wrapperScope?.cancel()
            val child = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
            wrapperScope = child
            return DacVolumePlayer(this, player, controller, routes.dacVolume, volumeStates, child, servers::artworkUrl, remote.orElse(RemotePlayback.None))
        }
        val builder = MediaLibrarySession.Builder(this, withDac(controller.player), LibraryCallback())
            // Notificación y pantalla de bloqueo: las portadas de servidores propios se firman al descargarlas.
            .setBitmapLoader(CacheBitmapLoader(CoverBitmapLoader(DataSourceBitmapLoader.Builder(this).build(), servers::artworkUrl)))
        // En la TV solo hay entrada Leanback: getLaunchIntentForPackage devuelve null.
        (packageManager.getLaunchIntentForPackage(packageName) ?: packageManager.getLeanbackLaunchIntentForPackage(packageName))?.let { launch ->
            builder.setSessionActivity(PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        session = builder.build()
        controller.onPlayerReplaced = { replacement -> session?.setPlayer(withDac(replacement)) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = controller.player
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        // El reproductor es del proceso (lo comparte la UI): solo se libera la sesión.
        mediaButtons.cancel()
        controller.onPlayerReplaced = null
        session?.release()
        factory.network.stop()
        controller.onPlaybackServiceDestroyed()
        routes.release()
        session = null
        scope.cancel()
        super.onDestroy()
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        /** Play con la app cerrada (botón multimedia, Bluetooth, coche): la cola guardada, en su posición. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            this@PlaybackService.controller.resumableQueue() ?: throw UnsupportedOperationException("No hay una cola guardada")
        }

        /**
         * Media3 1.11 solo da lectura a los controladores que no considera de confianza, y el puente de Wear OS del
         * reloj Galaxy entra en ese grupo: sin comandos no muestra título, portada ni botones. Ondara acepta a todos
         * los controladores con los comandos completos, como hacía Media3 hasta 1.10.
         */
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS)
                .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
                .build()

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            // Media3 también entrega las teclas del sistema a través de su sesión compatible sin isTrusted.
            return session.player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE) && mediaButtons.handle(intent)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(folder(ROOT, "Ondara"), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val items: List<MediaItem> = when {
                parentId == ROOT -> listOf(folder(FAVORITES, "Favoritos"), folder(HISTORY, "Historial"), folder(PLAYLISTS, "Playlists"))
                parentId == FAVORITES -> playable(library.favorites().first())
                parentId == HISTORY -> playable(library.history(100).first())
                parentId == PLAYLISTS -> library.playlists().first().map { folder(PLAYLIST_PREFIX + it.id, it.title) }
                parentId.startsWith(PLAYLIST_PREFIX) -> playable(library.playlistSongs(parentId.removePrefix(PLAYLIST_PREFIX)).first())
                else -> emptyList()
            }
            LibraryResult.ofItemList(ImmutableList.copyOf(items.drop(page * pageSize).take(pageSize)), params)
        }

        /** Los controladores externos solo envían ids: se completan con la URI y los metadatos reales. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.mapNotNull { item ->
                // Un controlador externo solo puede seleccionar documentos ya registrados por Ondara.
                val song = this@PlaybackService.controller.knownSong(item.mediaId) ?: item.toSong().takeUnless { it.isLocal }
                song?.toMediaItem()
            }.toMutableList(),
        )

        private fun playable(songs: List<Song>): List<MediaItem> {
            controller.register(songs)
            return songs.map { it.toMediaItem() }
        }

        private fun folder(id: String, title: String): MediaItem = MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).setExtras(Bundle.EMPTY).build(),
            )
            .build()
    }

    private companion object {
        const val ROOT = "root"
        const val FAVORITES = "favorites"
        const val HISTORY = "history"
        const val PLAYLISTS = "playlists"
        const val PLAYLIST_PREFIX = "pl:"
    }
}

/** Traduce pulsaciones del auricular y teclas de salto al controlador compartido. */
internal class HeadsetMediaButtons(
    private val playPause: () -> Unit,
    private val next: () -> Unit,
    private val previous: () -> Unit,
    private val play: () -> Unit,
    private val pause: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var taps = 0
    private val dispatch = Runnable {
        val count = taps
        taps = 0
        when (count) {
            1 -> playPause()
            2 -> next()
            3 -> previous()
        }
    }

    fun handle(intent: Intent): Boolean {
        if (intent.action != Intent.ACTION_MEDIA_BUTTON) return false
        val event = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
        if (event.keyCode != KeyEvent.KEYCODE_HEADSETHOOK && event.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (taps != 0) {
                handler.removeCallbacks(dispatch)
                dispatch.run()
            }
            val command = when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY -> play
                KeyEvent.KEYCODE_MEDIA_PAUSE -> pause
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> next
                KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> previous
                else -> return false
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) command()
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            handler.removeCallbacks(dispatch)
            if (++taps == 3) dispatch.run()
            else handler.postDelayed(dispatch, ViewConfiguration.getDoubleTapTimeout().toLong())
        }
        return true
    }

    fun cancel() {
        handler.removeCallbacks(dispatch)
        taps = 0
    }
}
