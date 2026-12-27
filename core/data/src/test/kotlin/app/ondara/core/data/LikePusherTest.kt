package app.ondara.core.data

import app.ondara.core.model.Song
import app.ondara.core.model.UserSettings
import app.ondara.source.innertube.InnerTubeClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** B6: los «Me gusta» de servidores propios y archivos locales no se envían a YouTube. */
class LikePusherTest {
    private val innerTube = mockk<InnerTubeClient> { coEvery { rate(any(), any()) } returns true }
    private val accounts = mockk<AccountStore> { every { activeCookie } returns "SAPISID=x" }
    private val settings = mockk<SettingsCache> { every { value } returns UserSettings(syncLikes = true) }
    private val pusher = LikePusher(innerTube, accounts, settings, mockk(relaxed = true))

    @Test fun `solo las canciones de YouTube llegan a YouTube`() = runTest {
        pusher.push("srv.casa:42", liked = true)
        pusher.push(Song.LOCAL_PREFIX + "content://media/1", liked = true)
        coVerify(exactly = 0) { innerTube.rate(any(), any()) }
        pusher.push("dQw4w9WgXcQ", liked = true)
        coVerify(exactly = 1) { innerTube.rate("dQw4w9WgXcQ", any()) }
    }
}
