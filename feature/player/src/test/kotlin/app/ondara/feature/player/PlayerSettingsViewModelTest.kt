package app.ondara.feature.player

import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.theme.PlayerLayout
import app.ondara.core.domain.CanvasController
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.model.CanvasState
import app.ondara.core.model.CanvasSurfaces
import app.ondara.core.model.PlayerState
import app.ondara.core.model.UserSettings
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** La misma preferencia observable llega al selector y al reproductor abierto. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerSettingsViewModelTest {
    @Test
    fun `elegir o restablecer Cine para Cupertino solo cambia ese tema`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = MemorySettings()
        val player = mockk<PlayerController>(relaxed = true)
        every { player.state } returns MutableStateFlow(PlayerState())
        every { player.streamInfo } returns MutableStateFlow<app.ondara.core.model.StreamInfo?>(null)
        val canvas = mockk<CanvasController>(relaxed = true)
        every { canvas.state } returns MutableStateFlow<CanvasState>(CanvasState.Idle)
        every { canvas.surfaces } returns MutableStateFlow(CanvasSurfaces())
        val video = mockk<app.ondara.core.domain.VideoModeController>(relaxed = true)
        every { video.state } returns MutableStateFlow<app.ondara.core.domain.VideoModeState>(app.ondara.core.domain.VideoModeState.Off)
        every { video.available } returns MutableStateFlow(false)
        every { video.notice } returns MutableStateFlow<String?>(null)
        every { video.videoSize } returns MutableStateFlow(0 to 0)
        every { video.qualities } returns MutableStateFlow(emptyList())
        val selector = PlayerSettingsViewModel(repository, player)
        val opened = PlayerViewModel(player, mockk<LibraryRepository>(relaxed = true), canvas, repository, video, mockk(relaxed = true), app.ondara.core.domain.RemotePlayback.None)
        try {
            runCurrent()
            selector.onEvent(PlayerSettingsEvent.Layout("cupertino", PlayerLayout.CINEMATIC))
            runCurrent()
            val choices = mapOf("mono" to "VINYL", "cupertino" to "CINEMATIC")
            assertEquals(choices, repository.settings.value.playerLayoutByTheme)
            assertEquals(choices, selector.state.value.settings.playerLayoutByTheme)
            assertEquals(choices, opened.state.value.settings.playerLayoutByTheme)
            selector.onEvent(PlayerSettingsEvent.Layout("cupertino", null))
            runCurrent()
            assertEquals(mapOf("mono" to "VINYL"), opened.state.value.settings.playerLayoutByTheme)
        } finally {
            selector.viewModelScope.cancel()
            opened.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private class MemorySettings : SettingsRepository {
        override val settings = MutableStateFlow(UserSettings(themeId = "cupertino", playerLayoutByTheme = mapOf("mono" to "VINYL")))
        override suspend fun update(transform: (UserSettings) -> UserSettings) {
            settings.value = transform(settings.value)
        }
    }
}
