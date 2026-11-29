package app.aether.core.designsystem.art

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HalftoneTreatmentTest {

    @Test
    fun halftoneDefaultsToMonochromeAndSupportsExplicitColour() {
        assertFalse(ArtTreatment.Halftone().colour)
        assertTrue(ArtTreatment.Halftone(dotDp = 2.4f, angle = 0.6f, contrast = 1.25f, colour = true).colour)
    }
}
