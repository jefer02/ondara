// El flujo y las transiciones entre páginas están adaptados de Mochy Music
// (github.com/realidkroo/Mochy-Music, GPL-3.0, ui/screens/setup/SetupWizardScreen.kt) — modificado para Ondara.
package app.ondara.feature.account

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.rememberReduceMotion
import app.ondara.core.domain.AccountRepository
import app.ondara.core.domain.ImportRepository
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.model.AccountsState
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.UserSettings
import app.ondara.core.ui.CollectEffects
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.Nav
import app.ondara.core.ui.ProfileBadge
import app.ondara.core.ui.perf.BlurProbe
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Páginas del onboarding v8, en el orden de Mochy (sin términos ni restauración, que Ondara no tiene). */
enum class OnboardingStep { PROFILE, HELLO, IMPORT, BLUR_WARNING, TUTORIAL, DONE, WELCOME_BACK }

/** Páginas que se reproducen una vez y avanzan solas: «Atrás» nunca vuelve a ellas. */
internal val AutoSteps = setOf(OnboardingStep.HELLO, OnboardingStep.DONE)

data class OnboardingUiState(
    val history: List<OnboardingStep> = emptyList(),
    val forward: Boolean = true,
    val name: String = "",
    val badge: ProfileBadge = ProfileBadge(),
    val photo: Bitmap? = null,
    val cropping: Bitmap? = null,
    val cardNumber: String = "",
    val joinedAtMs: Long = 0,
    val accounts: AccountsState = AccountsState(),
    val blur: BlurProbe.Result? = null,
    val blurJankPercent: Float = -1f,
    val disableBlur: Boolean = false,
    val link: String = "",
    val importing: Boolean = false,
    val importMessage: String? = null,
    val saving: Boolean = false,
    val error: String? = null,
) {
    val step: OnboardingStep? get() = history.lastOrNull()
}

sealed interface OnboardingEvent {
    data class Name(val name: String) : OnboardingEvent
    data class Photo(val uri: Uri) : OnboardingEvent
    data class SavePhoto(val crop: PhotoCrop) : OnboardingEvent
    data object CancelCrop : OnboardingEvent
    data class Probe(val percent: Float, val result: BlurProbe.Result?) : OnboardingEvent
    data class DisableBlur(val disabled: Boolean) : OnboardingEvent
    data class Link(val link: String) : OnboardingEvent
    data object ImportLink : OnboardingEvent
    data class Navigate(val nav: Nav) : OnboardingEvent
    data object Next : OnboardingEvent
    data object Back : OnboardingEvent
    data object Skip : OnboardingEvent
    data object Finish : OnboardingEvent

    /** La versión corta abre el tutorial; [tutorial] = false lo omite. */
    data class FromWelcomeBack(val tutorial: Boolean) : OnboardingEvent
}

sealed interface OnboardingEffect {
    data object Finished : OnboardingEffect
    data class Navigate(val nav: Nav) : OnboardingEffect
}

/** Siguiente página tras [current]. Pura (O(1)) para probarla en la JVM. */
internal fun nextStep(current: OnboardingStep, blur: BlurProbe.Verdict?, hasTutorial: Boolean): OnboardingStep = when (current) {
    OnboardingStep.PROFILE -> OnboardingStep.HELLO
    OnboardingStep.HELLO -> OnboardingStep.IMPORT
    OnboardingStep.IMPORT -> if (blur == BlurProbe.Verdict.LAGGY) OnboardingStep.BLUR_WARNING else afterSettings(hasTutorial)
    OnboardingStep.BLUR_WARNING -> afterSettings(hasTutorial)
    OnboardingStep.TUTORIAL, OnboardingStep.WELCOME_BACK -> OnboardingStep.DONE
    OnboardingStep.DONE -> OnboardingStep.DONE
}

private fun afterSettings(hasTutorial: Boolean) = if (hasTutorial) OnboardingStep.TUTORIAL else OnboardingStep.DONE

/** Página inicial: el onboarding completo, o la versión corta para quien ya usaba Ondara antes de v8. */
internal fun firstStep(settings: UserSettings): OnboardingStep =
    if (settings.onboardingDone && settings.onboardingVersion < UserSettings.ONBOARDING_V8) OnboardingStep.WELCOME_BACK
    else OnboardingStep.PROFILE

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val settings: SettingsRepository,
    accounts: AccountRepository,
    private val imports: ImportRepository,
    @ApplicationContext private val context: Context,
) : MviViewModel<OnboardingUiState, OnboardingEvent, OnboardingEffect>(OnboardingUiState()) {

    /** Lo fija la pantalla: sin tutorial (null) se salta su página. */
    var hasTutorial: Boolean = false

    init {
        viewModelScope.launch {
            val prefs = settings.settings.first()
            val tag = prefs.profileTag.takeIf { it > 0 } ?: newProfileTag()
            val joined = prefs.joinedAtMs.takeIf { it > 0 } ?: System.currentTimeMillis()
            val photo = prefs.avatarPath.takeIf { it.isNotBlank() }?.let { path -> withContext(Dispatchers.IO) { loadPhoto(path) } }
            setState {
                copy(
                    history = listOf(firstStep(prefs)), name = prefs.profileName, badge = ProfileBadge(prefs), photo = photo,
                    cardNumber = tag.toString(), joinedAtMs = joined, disableBlur = prefs.blurDisabled,
                )
            }
        }
        viewModelScope.launch { accounts.accounts.collect { setState { copy(accounts = it) } } }
    }

    @Suppress("CyclomaticComplexMethod") // un `when` plano, una rama por evento
    override fun onEvent(event: OnboardingEvent) {
        when (event) {
            is OnboardingEvent.Name -> setState { copy(name = event.name.take(MAX_USERNAME)) }
            is OnboardingEvent.Photo -> work {
                val bitmap = withContext(Dispatchers.IO) { decodeProfilePhoto(context, event.uri) }
                setState { copy(cropping = bitmap) }
            }
            OnboardingEvent.CancelCrop -> setState { copy(cropping = null) }
            is OnboardingEvent.SavePhoto -> {
                val source = state.value.cropping ?: return
                setState { copy(cropping = null) }
                work {
                    val path = withContext(Dispatchers.IO) { saveProfilePhoto(context.filesDir, source, event.crop) }
                    val photo = withContext(Dispatchers.IO) { loadPhoto(path) }
                    settings.update { it.copy(avatarPath = path, avatarRevision = it.avatarRevision + 1) }
                    setState { copy(badge = badge.copy(avatarPath = path, revision = badge.revision + 1), photo = photo) }
                }
            }
            is OnboardingEvent.Probe -> setState { copy(blur = event.result, blurJankPercent = event.percent) }
            is OnboardingEvent.DisableBlur -> work {
                settings.update { it.copy(blurDisabled = event.disabled) }
                setState { copy(disableBlur = event.disabled) }
            }
            is OnboardingEvent.Link -> setState { copy(link = event.link, importMessage = null) }
            OnboardingEvent.ImportLink -> importLink()
            is OnboardingEvent.Navigate -> emit(OnboardingEffect.Navigate(event.nav))
            OnboardingEvent.Next -> advance()
            OnboardingEvent.Back -> back()
            OnboardingEvent.Skip -> finish(skipped = true)
            OnboardingEvent.Finish -> finish(skipped = false)
            is OnboardingEvent.FromWelcomeBack -> go(if (event.tutorial && hasTutorial) OnboardingStep.TUTORIAL else OnboardingStep.DONE)
        }
    }

    private fun advance() {
        val current = state.value.step ?: return
        if (current == OnboardingStep.PROFILE && state.value.name.isBlank()) return
        if (current == OnboardingStep.DONE) return finish(skipped = false)
        go(nextStep(current, state.value.blur?.verdict, hasTutorial), replaceCurrent = current == OnboardingStep.HELLO)
    }

    private fun go(step: OnboardingStep, replaceCurrent: Boolean = false) = setState {
        val base = if (replaceCurrent && history.size > 1) history.dropLast(1) else history
        copy(history = base + step, forward = true)
    }

    private fun back() = setState {
        // Las páginas automáticas no se vuelven a ver al retroceder.
        var trimmed = history.dropLast(1)
        while (trimmed.size > 1 && trimmed.last() in AutoSteps) trimmed = trimmed.dropLast(1)
        if (trimmed.isEmpty()) this else copy(history = trimmed, forward = false)
    }

    private fun importLink() {
        val link = state.value.link.trim()
        if (link.isEmpty() || state.value.importing) return
        viewModelScope.launch {
            setState { copy(importing = true, importMessage = null) }
            val message = try {
                val result = imports.importYouTubePlaylist(link)
                "Playlist importada: ${result.matched} de ${result.total} canciones"
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                error.message?.let { "No se pudo importar: $it" } ?: "No se pudo importar la playlist"
            }
            setState { copy(importing = false, importMessage = message, link = if (message.startsWith("Playlist")) "" else link) }
        }
    }

    private fun finish(skipped: Boolean) {
        if (state.value.saving) return
        val current = state.value
        work {
            setState { copy(saving = true) }
            settings.update {
                it.copy(
                    profileName = if (skipped && current.name.isBlank()) it.profileName else current.name.trim(),
                    profileTag = current.cardNumber.toLongOrNull() ?: it.profileTag,
                    joinedAtMs = it.joinedAtMs.takeIf { time -> time > 0 } ?: current.joinedAtMs,
                    onboardingDone = true,
                    onboardingVersion = UserSettings.ONBOARDING_V8,
                    blurProbeJankPercent = if (current.blurJankPercent >= 0f) current.blurJankPercent else it.blurProbeJankPercent,
                )
            }
            emit(OnboardingEffect.Finished)
        }
    }

    private fun work(action: suspend () -> Unit) {
        viewModelScope.launch {
            try { action() } catch (error: CancellationException) { throw error } catch (error: Exception) {
                setState { copy(error = error.message ?: "No se pudieron guardar los cambios", saving = false) }
            }
        }
    }

    private fun loadPhoto(path: String): Bitmap? = File(path).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.absolutePath) }
}

/**
 * Onboarding v8 (estilo Mochy) en una hoja de esquinas redondeadas sobre negro. [tutorial] es el tutorial
 * interactivo del reproductor; si es null su página se salta.
 */
@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
    onNavigate: (Nav) -> Unit,
    modifier: Modifier = Modifier,
    tutorial: (@Composable (onDone: () -> Unit) -> Unit)? = null,
    viewModel: OnboardingViewModel = hiltViewModel(),
) {
    viewModel.hasTutorial = tutorial != null
    val state by viewModel.state.collectAsStateWithLifecycle()
    val event = viewModel::onEvent
    val effects = !rememberReduceMotion() && !OndaraTheme.motion.reduced && OndaraTheme.tier != PerformanceTier.MINIMAL
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { event(OnboardingEvent.Photo(it)) } }
    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            OnboardingEffect.Finished -> onFinished()
            is OnboardingEffect.Navigate -> onNavigate(effect.nav)
        }
    }
    val step = state.step
    BackHandler(enabled = state.history.size > 1 && step !in AutoSteps) { event(OnboardingEvent.Back) }
    val card = CardInfo(state.name, state.photo, state.cardNumber, joinedText(state.joinedAtMs.takeIf { it > 0 } ?: System.currentTimeMillis()))

    Box(modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.fillMaxSize().statusBarsPadding().padding(top = 8.dp).clip(Onb.SheetShape).background(Onb.Page)) {
            if (step != null) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        val auto = targetState in AutoSteps || initialState in AutoSteps
                        when {
                            !effects -> fadeIn(tween(220)) togetherWith fadeOut(tween(160))
                            auto -> (fadeIn(tween(420)) + scaleIn(tween(520), initialScale = 0.96f)) togetherWith fadeOut(tween(260))
                            state.forward -> slideInHorizontally(tween(380)) { it / 3 } + fadeIn(tween(320)) togetherWith
                                slideOutHorizontally(tween(380)) { -it / 4 } + fadeOut(tween(220))
                            else -> slideInHorizontally(tween(380)) { -it / 3 } + fadeIn(tween(320)) togetherWith
                                slideOutHorizontally(tween(380)) { it / 4 } + fadeOut(tween(220))
                        }.using(SizeTransform(clip = false))
                    },
                    label = "Onboarding",
                    modifier = Modifier.fillMaxSize(),
                ) { current ->
                    when (current) {
                        OnboardingStep.PROFILE -> ProfilePage(
                            card, effects,
                            badge = state.badge,
                            onUsernameChange = { event(OnboardingEvent.Name(it)) },
                            onPhotoClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            onNext = { event(OnboardingEvent.Next) },
                        )
                        OnboardingStep.HELLO -> HelloCardStep(
                            card, effects,
                            onProbe = { probe, result -> event(OnboardingEvent.Probe(probe?.slowRatio?.times(100f) ?: -1f, result)) },
                            onFinished = { event(OnboardingEvent.Next) },
                        )
                        OnboardingStep.IMPORT -> ImportPage(
                            youtube = state.accounts.activeYouTube?.name, spotify = state.accounts.spotify?.name,
                            link = state.link, importing = state.importing, message = state.importMessage,
                            onLinkChange = { event(OnboardingEvent.Link(it)) }, onImportLink = { event(OnboardingEvent.ImportLink) },
                            onConnectYouTube = { event(OnboardingEvent.Navigate(Nav.Login)) },
                            onConnectSpotify = { event(OnboardingEvent.Navigate(Nav.SpotifyConnect)) },
                            onNext = { event(OnboardingEvent.Next) },
                        )
                        OnboardingStep.BLUR_WARNING -> BlurWarningPage(
                            state.disableBlur, { event(OnboardingEvent.DisableBlur(it)) }, state.blur?.summary,
                            onContinue = { event(OnboardingEvent.Next) },
                        )
                        OnboardingStep.TUTORIAL -> tutorial?.invoke { event(OnboardingEvent.Next) }
                        OnboardingStep.DONE -> DoneStep(card, effects, onFinished = { event(OnboardingEvent.Finish) })
                        OnboardingStep.WELCOME_BACK -> WelcomeBackPage(
                            card, hasTutorial = tutorial != null,
                            onTutorial = { event(OnboardingEvent.FromWelcomeBack(tutorial = true)) },
                            onContinue = { event(OnboardingEvent.FromWelcomeBack(tutorial = false)) },
                        )
                    }
                }
            }
            // Asa de la hoja.
            Box(Modifier.align(Alignment.TopCenter).padding(top = 12.dp).width(120.dp).height(4.dp).clip(CircleShape).background(Color(0xFF5A5A5A)))
            if (step == OnboardingStep.PROFILE || step == OnboardingStep.IMPORT) {
                Text(
                    "Omitir", style = onbStyle(14.sp), color = Onb.Muted,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = 20.dp).clip(CircleShape)
                        .clickable(enabled = !state.saving) { event(OnboardingEvent.Skip) }
                        .semantics { contentDescription = "Omitir configuración" }.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
            state.error?.let {
                Text(it, style = onbStyle(13.sp), color = Color(0xFFFF8A80),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 90.dp, start = 28.dp, end = 28.dp))
            }
        }
        state.cropping?.let { bitmap ->
            CropProfilePhoto(bitmap, onDismiss = { event(OnboardingEvent.CancelCrop) }, onSave = { event(OnboardingEvent.SavePhoto(it)) })
        }
    }
}

/** «Ver mi tarjeta» desde el Perfil: la tarjeta plateada a pantalla completa, inclinable. */
@Composable
fun ProfileCardScreen(name: String, photoPath: String, tag: Long, joinedAtMs: Long, onBack: () -> Unit) {
    val effects = !rememberReduceMotion() && OndaraTheme.tier != PerformanceTier.MINIMAL
    val tilt = rememberDeviceTilt(enabled = effects)
    val card = CardInfo(name, photoPath.takeIf { it.isNotBlank() }?.let(::File), tag.takeIf { it > 0 }?.toString() ?: "—",
        joinedText(joinedAtMs.takeIf { it > 0 } ?: System.currentTimeMillis()))
    BackHandler(onBack = onBack)
    Box(Modifier.fillMaxSize().background(Onb.Page).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
        ProfileIdCard(
            card, silver = true,
            sheen = { 0.5f + tilt.rotationY / 30f },
            modifier = Modifier.padding(28.dp).graphicsLayer {
                rotationX = tilt.rotationX
                rotationY = tilt.rotationY
                cameraDistance = 14f * density
            },
        )
        Text("Toca para cerrar", style = onbStyle(13.sp), color = Onb.Muted,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp))
    }
}
