package app.ondara.tv

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.metrics.performance.JankStats
import app.ondara.core.designsystem.theme.ThemeStore
import app.ondara.core.designsystem.theme.rememberReduceMotion
import app.ondara.core.domain.PlayerController
import app.ondara.core.tvui.KeyRepeatThrottle
import app.ondara.core.tvui.TvTheme
import dagger.hilt.android.AndroidEntryPoint
import androidx.compose.runtime.Composable
import app.ondara.tv.update.TvUpdateActions
import app.ondara.tv.update.TvUpdateDialog
import app.ondara.tv.update.isDialog
import app.ondara.tv.update.TvUpdates
import app.ondara.tv.player.TvVideoBackground
import app.ondara.tv.connect.TvConnect
import app.ondara.tv.connect.TvPairingDialog
import app.ondara.tv.connect.TvPairingUi
import app.ondara.tv.settings.LocalTvConnectSettings
import app.ondara.tv.settings.TvConnectSettingsModel
import app.ondara.tv.settings.TvPhoneRow
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Única Activity de Ondara TV. Todo se maneja con cruceta, OK y Atrás; los botones multimedia del control (Play,
 * Pausa, Siguiente, Anterior, avance y retroceso) controlan la reproducción en cualquier pantalla.
 */
@AndroidEntryPoint
class TvActivity : ComponentActivity() {
    @Inject lateinit var governor: TvPerformanceGovernor

    @Inject lateinit var player: PlayerController

    @Inject lateinit var themes: ThemeStore

    @Inject lateinit var playActions: TvPlayActions

    @Inject lateinit var updates: TvUpdates

    @Inject lateinit var videoBackground: TvVideoBackground

    @Inject lateinit var connect: TvConnect

    private var tracker: JankStats? = null
    private val throttle = KeyRepeatThrottle()

    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private val refreshListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            val display = window.decorView.display ?: return
            if (display.displayId == displayId) governor.refreshRate(display.refreshRate)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updates.checkOnStart()
        connect.bind()
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        setContent {
            val tier by governor.tier.collectAsStateWithLifecycle()
            val needsProbe by governor.needsProbe.collectAsStateWithLifecycle()
            val spec = remember { themes.default }
            val hasQueueFlow = remember { player.state.map { it.current != null }.distinctUntilChanged() }
            val dialogFlow = remember { updates.state.map { it.isDialog }.distinctUntilChanged() }
            val updateDialogOpen by dialogFlow.collectAsStateWithLifecycle(false)
            val hasQueue by hasQueueFlow.collectAsStateWithLifecycle(false)
            val videoPlaying by videoBackground.playing.collectAsStateWithLifecycle()
            val pairingOpen by remember { connect.prompt.map { it != null }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
            val openPlayer = remember { merge(playActions.started, connect.openPlayer) }
            TvTheme(
                spec,
                tier = tier,
                reduceMotion = rememberReduceMotion(),
                videoPlaying = videoPlaying,
                clipHardware = governor.clipHardware,
            ) {
                CompositionLocalProvider(LocalTvConnectSettings provides connectSettings()) {
                    TvRoot(
                        version = version,
                        isPlaying = { player.state.value.isPlayingOrBuffering },
                        needsProbe = needsProbe,
                        onProbe = governor::probeMeasured,
                        onExit = { stop ->
                            if (stop && player.state.value.isPlayingOrBuffering) player.togglePlayPause()
                            finish()
                        },
                        onNavigated = governor::navigated,
                        hasQueue = hasQueue,
                        openPlayer = openPlayer,
                        dialogOpen = updateDialogOpen || pairingOpen,
                        openSearch = connect.openSearch,
                        overlay = {
                            UpdateDialogHost()
                            PairingDialogHost()
                        },
                    )
                }
            }
        }
    }

    /** Recoge el estado del actualizador aquí dentro: cada 1 % de descarga solo recompone el diálogo. */
    @Composable
    private fun UpdateDialogHost() {
        val state by updates.state.collectAsStateWithLifecycle()
        val actions = remember { TvUpdateActions(updates::download, updates::install, updates::dismiss) }
        TvUpdateDialog(state, actions)
    }

    /** Código de emparejamiento de Ondara Connect encima de todo (Atrás lo cancela). */
    @Composable
    private fun PairingDialogHost() {
        val prompt by connect.prompt.collectAsStateWithLifecycle()
        prompt?.let { TvPairingDialog(TvPairingUi(it.deviceName, it.code, it.expiresAtMs), connect::cancelPairing) }
    }

    /** Ajustes › Teléfonos conectados. */
    @Composable
    private fun connectSettings(): TvConnectSettingsModel {
        val phones by connect.phones.collectAsStateWithLifecycle()
        val connected by connect.connected.collectAsStateWithLifecycle()
        val scope = rememberCoroutineScope()
        val name = remember { connect.tvName() }
        return remember(phones, connected) {
            TvConnectSettingsModel(name, phones.map { TvPhoneRow(it.id, it.name, it.pairedAtMs, it.id in connected) }) { phone ->
                scope.launch { connect.forget(phone.id) }
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onResume() {
        super.onResume()
        updates.onResume()
        displays?.registerDisplayListener(refreshListener, null)
        governor.resume(window.decorView.display?.refreshRate ?: windowManager.defaultDisplay.refreshRate)
        runCatching {
            val existing = tracker
            if (existing == null) tracker = JankStats.createAndTrack(window, governor::frame) else existing.isTrackingEnabled = true
        }
    }

    override fun onPause() {
        displays?.unregisterDisplayListener(refreshListener)
        runCatching { tracker?.isTrackingEnabled = false }
        governor.pause()
        super.onPause()
    }

    // Falso positivo conocido: androidx.core marca su ComponentActivity.dispatchKeyEvent como @RestrictTo, pero el
    // método que se sobrescribe es Activity.dispatchKeyEvent, API pública. Hace falta aquí y no en onKeyDown para
    // filtrar la repetición de flechas antes de que Compose mueva el foco.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            governor.interaction()
            if (event.keyCode in ARROWS && !throttle.accept(event.keyCode, event.repeatCount, SystemClock.uptimeMillis())) return true
            if (event.keyCode in MEDIA_KEYS) {
                // Mantener Siguiente no salta veinte canciones: solo cuenta la primera pulsación.
                if (event.repeatCount == 0) media(event.keyCode)
                return true
            }
        } else if (event.keyCode in MEDIA_KEYS) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Botones multimedia del control. Play y Pausa sueltos no alternan: solo actúan si cambian algo. */
    private fun media(keyCode: Int) {
        val playing = player.state.value.isPlayingOrBuffering
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> player.togglePlayPause()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (!playing) player.togglePlayPause()
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> if (playing) player.togglePlayPause()
            KeyEvent.KEYCODE_MEDIA_NEXT -> player.next()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> player.previous()
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> player.seekBy(SEEK_MS)
            KeyEvent.KEYCODE_MEDIA_REWIND -> player.seekBy(-SEEK_MS)
        }
    }

    private companion object {
        const val SEEK_MS = 10_000L
        val ARROWS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
        val MEDIA_KEYS = setOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND,
        )
    }
}
