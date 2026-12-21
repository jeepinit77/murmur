package app.murmur.playback

import app.murmur.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedStepsTest {
    @Test fun stepsCoverTheWholeRangeTheAppAllows() {
        assertEquals(Settings.MIN_SPEED, SpeedSteps.ALL.first())
        assertEquals(Settings.MAX_SPEED, SpeedSteps.ALL.last())
    }

    @Test fun fasterGoesPastTwo() {
        assertEquals(2.5f, SpeedSteps.faster(2.0f))
        assertEquals(3.0f, SpeedSteps.faster(2.5f))
        assertNull(SpeedSteps.faster(Settings.MAX_SPEED))
    }

    @Test fun speedsSetInTheAppMoveToTheNearestStep() {
        // 2.3× was set with the in-app slider.
        assertEquals(2.5f, SpeedSteps.faster(2.3f))
        assertEquals(2.0f, SpeedSteps.slower(2.3f))
        assertEquals(2.5f, SpeedSteps.slower(3.0f))
    }
}
