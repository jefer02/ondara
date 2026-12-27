package app.ondara.source.resolver

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException

class NewPipeRefusalTest {
    @Test
    fun `el aviso antibot y el no disponible generico son pasajeros`() {
        assertTrue(SignInConfirmNotBotException("Sign in to confirm you're not a bot").isTemporaryRefusal())
        assertTrue(ContentNotAvailableException("Got error: \"Please try again later\"").isTemporaryRefusal())
        assertFalse(AgeRestrictedContentException("age").isTemporaryRefusal())
        assertFalse(ParsingException("firma").isTemporaryRefusal())
    }

    @Test
    fun `traduce cada rechazo de NewPipe a su clase de acceso`() {
        fun kind(error: ParsingException) = (error.asAccessFailure() as StreamAccessException).kind
        assertEquals(StreamAccessException.Kind.AGE, kind(AgeRestrictedContentException("age")))
        assertEquals(StreamAccessException.Kind.REGION, kind(GeographicRestrictionException("country")))
        assertEquals(StreamAccessException.Kind.UNAVAILABLE, kind(PrivateContentException("private")))
        assertEquals(StreamAccessException.Kind.TEMPORARY, kind(SignInConfirmNotBotException("bot")))
        assertEquals(StreamAccessException.Kind.TEMPORARY, kind(ContentNotAvailableException("unavailable")))
        assertTrue((PrivateContentException("private").asAccessFailure() as StreamAccessException).definitive)
        assertFalse((SignInConfirmNotBotException("bot").asAccessFailure() as StreamAccessException).definitive)
    }

    @Test
    fun `un fallo de analisis del JS se conserva para renovar el reproductor`() {
        val parsing = ParsingException("No se pudo descifrar la firma")
        assertSame(parsing, parsing.asAccessFailure())
    }
}
