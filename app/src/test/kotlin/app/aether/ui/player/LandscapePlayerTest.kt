package app.aether.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LandscapePlayerTest {
    @Test
    fun `landscape player activates only when wider than tall and at least 560 dp wide`() {
        assertFalse(landscapePlayerAvailable(412.dp, 915.dp))
        assertFalse(landscapePlayerAvailable(600.dp, 600.dp))
        assertFalse(landscapePlayerAvailable(559.dp, 380.dp))
        assertTrue(landscapePlayerAvailable(560.dp, 360.dp))
        assertTrue(landscapePlayerAvailable(844.dp, 390.dp))
        assertTrue(landscapePlayerAvailable(1280.dp, 800.dp))
    }

    @Test
    fun `compact height follows BitChord 440 dp threshold`() {
        assertTrue(landscapeCompactHeight(350.dp))
        assertTrue(landscapeCompactHeight(439.dp))
        assertFalse(landscapeCompactHeight(440.dp))
        assertFalse(landscapeCompactHeight(760.dp))
    }

    @Test
    fun `stage respects camera cutout, nav bars, artwork proportions, and 1100 dp max measure`() {
        val phone = LandscapeStage(
            w = 844.dp,
            h = 390.dp,
            safeLeft = 40.dp,
            safeTop = 24.dp,
            safeRight = 16.dp,
            safeBottom = 16.dp,
        )
        assertTrue(phone.compact)
        assertTrue(phone.close.x >= 40.dp)
        assertTrue(phone.cast.x + phone.cast.w <= phone.film.x)
        assertTrue(phone.film.x + phone.film.w <= phone.fullscreen.x)
        assertTrue(phone.fullscreen.x + phone.fullscreen.w <= 844.dp - 16.dp)
        assertTrue(phone.rightPane.x + phone.rightPane.w <= 844.dp - 16.dp)
        assertEquals(phone.cover.w, phone.cover.h)
        assertEquals(phone.print.w * 1.25f, phone.print.h)
        assertTrue(phone.cover.y + phone.cover.h < phone.actions.y)
        assertTrue(phone.actions.y + phone.actions.h <= 390.dp - 16.dp)
        assertTrue(phone.cover.x + phone.cover.w < phone.rightPane.x)
        assertEquals(phone.actions.y, phone.rightActions.y)
        assertEquals(phone.rightPane.x, phone.rightActions.x)
        val relCover = phone.cover.relativeTo(phone.artSlot)
        val relPrint = phone.print.relativeTo(phone.artSlot)
        assertTrue(relCover.x >= 0.dp && relCover.y >= 0.dp)
        assertTrue(relCover.x + relCover.w <= phone.artSlot.w && relCover.y + relCover.h <= phone.artSlot.h)
        assertTrue(relPrint.x >= 0.dp && relPrint.y >= 0.dp)
        assertTrue(relPrint.x + relPrint.w <= phone.artSlot.w && relPrint.y + relPrint.h <= phone.artSlot.h)

        val tablet = LandscapeStage(
            w = 1600.dp,
            h = 900.dp,
            safeLeft = 0.dp,
            safeTop = 24.dp,
            safeRight = 0.dp,
            safeBottom = 24.dp,
        )
        assertFalse(tablet.compact)
        val totalSpan = (tablet.fullscreen.x + tablet.fullscreen.w) - tablet.close.x
        assertTrue(totalSpan <= LandscapePlayerMaxWidth)
    }
}
