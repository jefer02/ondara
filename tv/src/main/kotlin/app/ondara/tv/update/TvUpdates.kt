package app.ondara.tv.update

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import app.ondara.core.update.ApkFlavor
import app.ondara.core.update.AppUpdate
import app.ondara.core.update.UpdateCheck
import app.ondara.core.update.checkAppUpdate
import app.ondara.core.update.downloadUpdate
import app.ondara.core.update.launchInstaller
import app.ondara.core.update.openInstallPermissionSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import app.ondara.tv.BuildConfig
import kotlinx.coroutines.launch

/** Estado del actualizador de TV. Los pasos con [AppUpdate] se enseñan en un diálogo; el resto, en Ajustes. */
sealed interface TvUpdateState {
    data object Idle : TvUpdateState
    data object Checking : TvUpdateState
    data object UpToDate : TvUpdateState
    data object CheckFailed : TvUpdateState
    data class Available(val update: AppUpdate) : TvUpdateState
    data class Downloading(val update: AppUpdate, val progress: Float) : TvUpdateState

    /** Descargado; falta autorizar «Instalar apps desconocidas» para Ondara TV. */
    data class NeedsPermission(val update: AppUpdate, val apk: File) : TvUpdateState

    /** El instalador de Android está abierto (o se cerró sin instalar). */
    data class Installing(val update: AppUpdate, val apk: File) : TvUpdateState
    data class Failed(val update: AppUpdate, val message: String) : TvUpdateState
}

/** Si el paso se enseña como diálogo encima de cualquier pantalla. */
val TvUpdateState.isDialog: Boolean
    get() = this is TvUpdateState.Available || this is TvUpdateState.Downloading || this is TvUpdateState.NeedsPermission ||
        this is TvUpdateState.Installing || this is TvUpdateState.Failed

/**
 * Actualizaciones de Ondara TV, igual que en el teléfono: el último release de GitHub, el APK `Ondara-TV-<versión>.apk`
 * del mismo release (misma versión y misma clave de firma que el teléfono) y su SHA-256 de `SHA256SUMS.txt`. Android
 * comprueba la firma al instalar. Se consulta al abrir la app (una vez por proceso, no en las versiones de prueba) y a
 * mano desde Ajustes. «Más tarde» no vuelve a ofrecer la misma versión hasta el próximo arranque.
 */
@Singleton
class TvUpdates @Inject constructor(@ApplicationContext private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<TvUpdateState>(TvUpdateState.Idle)
    val state: StateFlow<TvUpdateState> = _state.asStateFlow()
    private var job: Job? = null
    private var checkJob: Job? = null
    private var autoChecked = false
    private var dismissed: String? = null
    private var manualPending = false

    private val info by lazy { context.packageManager.getPackageInfo(context.packageName, 0) }
    private val installedCode: Int get() = PackageInfoCompat.getLongVersionCode(info).toInt()
    val versionName: String get() = info.versionName.orEmpty()

    fun checkOnStart() {
        // Las versiones de prueba y de medición van firmadas con otra clave: no pueden instalar un APK publicado.
        if (autoChecked || !BuildConfig.CHECK_UPDATES) return
        autoChecked = true
        check(manual = false)
    }

    fun check(manual: Boolean = true) {
        if (_state.value.isDialog || _state.value == TvUpdateState.Checking) return
        if (manual) _state.value = TvUpdateState.Checking
        // Una sola consulta a la vez: si la del arranque sigue en curso, la manual espera su resultado (y lo enseña).
        if (checkJob?.isActive == true) {
            manualPending = manualPending || manual
            return
        }
        manualPending = manual
        checkJob = scope.launch {
            val result = checkAppUpdate(installedCode, versionName, ApkFlavor.TV)
            val manual = manualPending
            // Si mientras tanto empezó otro paso (una descarga), la consulta ya no manda.
            if (_state.value.isDialog) return@launch
            _state.value = when {
                result is UpdateCheck.Available && (manual || result.update.version != dismissed) -> TvUpdateState.Available(result.update)
                !manual -> TvUpdateState.Idle
                result is UpdateCheck.Failed -> TvUpdateState.CheckFailed
                else -> TvUpdateState.UpToDate
            }
        }
    }

    fun download() {
        val update = currentUpdate() ?: return
        job?.cancel()
        _state.value = TvUpdateState.Downloading(update, 0f)
        job = scope.launch {
            try {
                val apk = downloadUpdate(context, update) { p ->
                    // La lectura en curso puede terminar después de «Cancelar»: solo se actualiza esta misma descarga.
                    _state.update { s -> if (s is TvUpdateState.Downloading && s.update == update) TvUpdateState.Downloading(update, p) else s }
                }
                if (_state.value !is TvUpdateState.Downloading) return@launch
                install(update, apk)
            } catch (e: IOException) {
                if (_state.value !is TvUpdateState.Downloading) return@launch
                _state.value = TvUpdateState.Failed(update, "No se pudo descargar la actualización (${e.message}). Inténtalo de nuevo.")
            }
        }
    }

    /** Reintenta la instalación con el APK ya descargado (botón «Instalar»). */
    fun install() {
        when (val s = _state.value) {
            is TvUpdateState.NeedsPermission -> install(s.update, s.apk)
            is TvUpdateState.Installing -> install(s.update, s.apk)
            else -> Unit
        }
    }

    /** Al volver a la app desde los Ajustes del televisor: si ya se autorizó, la instalación sigue sola. */
    fun onResume() {
        val s = _state.value as? TvUpdateState.NeedsPermission ?: return
        if (context.packageManager.canRequestPackageInstalls()) install(s.update, s.apk)
    }

    fun dismiss() {
        job?.cancel()
        dismissed = currentUpdate()?.version
        _state.value = TvUpdateState.Idle
    }

    /** Cierra los avisos de Ajustes («al día», «no se pudo comprobar»). */
    fun clearCheck() {
        if (!_state.value.isDialog && _state.value != TvUpdateState.Checking) _state.value = TvUpdateState.Idle
    }

    private fun install(update: AppUpdate, apk: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.value = TvUpdateState.NeedsPermission(update, apk)
            openInstallPermissionSettings(context)
            return
        }
        _state.value = TvUpdateState.Installing(update, apk)
        try {
            launchInstaller(context, apk)
        } catch (_: ActivityNotFoundException) {
            _state.value = TvUpdateState.Failed(update, "Este televisor no tiene instalador de paquetes disponible.")
        }
    }

    private fun currentUpdate(): AppUpdate? = when (val s = _state.value) {
        is TvUpdateState.Available -> s.update
        is TvUpdateState.Downloading -> s.update
        is TvUpdateState.NeedsPermission -> s.update
        is TvUpdateState.Installing -> s.update
        is TvUpdateState.Failed -> s.update
        else -> null
    }
}
