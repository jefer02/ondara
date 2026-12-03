package app.ondara.core.domain.provider

import app.ondara.core.model.AudioQualityInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PickCandidateTest {
    private fun c(tier: StreamingTier) = StreamCandidate(tier, "https://x/$tier", AudioQualityInfo(tier.name, 0))

    @Test fun `exacto`() = assertEquals(StreamingTier.HIGH, pickCandidate(listOf(c(StreamingTier.LOSSLESS), c(StreamingTier.HIGH)), StreamingTier.HIGH)?.tier)

    @Test fun `sin lossless baja al mejor con pérdida`() =
        assertEquals(StreamingTier.HIGH, pickCandidate(listOf(c(StreamingTier.LOW), c(StreamingTier.HIGH)), StreamingTier.LOSSLESS)?.tier)

    @Test fun `nunca sube si hay algo inferior`() =
        assertEquals(StreamingTier.LOW, pickCandidate(listOf(c(StreamingTier.LOSSLESS), c(StreamingTier.LOW)), StreamingTier.MEDIUM)?.tier)

    @Test fun `solo hay superior`() = assertEquals(StreamingTier.LOSSLESS, pickCandidate(listOf(c(StreamingTier.LOSSLESS)), StreamingTier.LOW)?.tier)

    @Test fun `vacío`() = assertNull(pickCandidate(emptyList(), StreamingTier.HIGH))
}
