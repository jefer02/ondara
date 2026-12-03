package app.ondara.feature.account

import app.ondara.core.model.UserSettings
import app.ondara.core.ui.perf.BlurProbe.Verdict
import java.util.Locale
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OnboardingFlowTest {
    @Test fun `flujo completo con aviso cuando el desenfoque da tirones`() {
        var step = OnboardingStep.PROFILE
        val visited = mutableListOf(step)
        while (step != OnboardingStep.DONE) {
            step = nextStep(step, Verdict.LAGGY, hasTutorial = true)
            visited += step
        }
        assertEquals(
            listOf(OnboardingStep.PROFILE, OnboardingStep.HELLO, OnboardingStep.IMPORT, OnboardingStep.BLUR_WARNING,
                OnboardingStep.TUTORIAL, OnboardingStep.DONE),
            visited,
        )
    }

    @Test fun `el aviso se omite si el teléfono rinde bien o no aplica`() {
        assertEquals(OnboardingStep.TUTORIAL, nextStep(OnboardingStep.IMPORT, Verdict.FINE, hasTutorial = true))
        assertEquals(OnboardingStep.DONE, nextStep(OnboardingStep.IMPORT, Verdict.NOT_APPLICABLE, hasTutorial = false))
        assertEquals(OnboardingStep.DONE, nextStep(OnboardingStep.IMPORT, null, hasTutorial = false))
    }

    @Test fun `quien ya usaba Ondara ve la versión corta una sola vez`() {
        assertEquals(OnboardingStep.PROFILE, firstStep(UserSettings()))
        assertEquals(OnboardingStep.WELCOME_BACK, firstStep(UserSettings(onboardingDone = true, onboardingVersion = 1)))
        assertEquals(OnboardingStep.WELCOME_BACK, firstStep(UserSettings(onboardingDone = true)))
        assertEquals(OnboardingStep.DONE, nextStep(OnboardingStep.WELCOME_BACK, null, hasTutorial = false))
    }

    @Test fun `tarjeta de identidad`() {
        assertEquals("{username}", idCardName("  "))
        assertEquals("jefer", idCardName(" jefer "))
        // 2 dic 2026 a mediodía UTC.
        assertEquals("unido el 2 dic 2026", joinedText(1_796_212_800_000L, Locale.forLanguageTag("es")))
        repeat(50) {
            val tag = newProfileTag(Random(it))
            assertEquals(14, tag.toString().length)
            assertTrue(tag > 0)
        }
    }
}
