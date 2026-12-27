package app.ondara.playback

import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import app.ondara.core.model.ArtworkRef
import app.ondara.playback.audio.CoverBitmapLoader
import com.google.common.util.concurrent.Futures
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.ExecutionException

/** A1: la notificación y el reloj firman las portadas `ondara-cover://` solo al descargarlas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoverBitmapLoaderTest {
    private val requested = slot<Uri>()
    private val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    private val delegate = mockk<BitmapLoader> { every { loadBitmap(capture(requested)) } returns Futures.immediateFuture(bitmap) }
    private val ref = ArtworkRef.of("srv.nd", "al-1")

    @Test fun `firma las referencias y deja pasar las demás`() {
        val loader = CoverBitmapLoader(delegate) { if (it == ref) "https://music.example.org/rest/getCoverArt.view?id=al-1&t=x" else null }
        assertEquals(bitmap, loader.loadBitmap(Uri.parse(ref)).get())
        assertEquals("https://music.example.org/rest/getCoverArt.view?id=al-1&t=x", requested.captured.toString())
        loader.loadBitmap(Uri.parse("https://i.ytimg.com/a.jpg")).get()
        assertEquals("https://i.ytimg.com/a.jpg", requested.captured.toString())
    }

    @Test fun `sin servidor la carga falla sin pedir nada`() {
        val loader = CoverBitmapLoader(delegate) { null }
        val error = runCatching { loader.loadBitmap(Uri.parse(ref)).get() }.exceptionOrNull()
        assertTrue(error is ExecutionException)
        assertTrue(!requested.isCaptured)
    }
}
