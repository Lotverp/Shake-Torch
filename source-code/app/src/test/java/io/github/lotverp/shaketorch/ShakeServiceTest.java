package io.github.lotverp.shaketorch;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ShakeServiceTest {

    @Test
    public void isProximityCovered_binarySensor_detectsNearAndFar() {
        assertTrue(ShakeService.isProximityCovered(0.0f, 5.0f));
        assertFalse(ShakeService.isProximityCovered(5.0f, 5.0f));

        assertTrue(ShakeService.isProximityCovered(0.0f, 1.0f));
        assertFalse(ShakeService.isProximityCovered(1.0f, 1.0f));
    }

    @Test
    public void isProximityCovered_largeMaxRange_capsNearThresholdAtFiveCm() {
        assertTrue(ShakeService.isProximityCovered(3.0f, 10.0f));
        assertFalse(ShakeService.isProximityCovered(5.0f, 10.0f));
        assertFalse(ShakeService.isProximityCovered(10.0f, 10.0f));
    }

    @Test
    public void isProximityCovered_invalidOrUnknownMaxRange_handlesSafely() {
        assertFalse(ShakeService.isProximityCovered(-1.0f, 5.0f));
        assertFalse(ShakeService.isProximityCovered(Float.NaN, 5.0f));
        assertTrue(ShakeService.isProximityCovered(0.0f, 0.0f));
        assertFalse(ShakeService.isProximityCovered(1.0f, 0.0f));
    }

    @Test
    public void getEffectiveThreshold_wideOrUnknownSensor_usesRawCurve() {
        assertEquals(44.0f, ShakeService.getEffectiveThreshold(0, 156.9f), 0.001f);
        assertEquals(24.0f, ShakeService.getEffectiveThreshold(4, 156.9f), 0.001f);
        assertEquals(7.5f, ShakeService.getEffectiveThreshold(9, 156.9f), 0.001f);
        assertEquals(24.0f, ShakeService.getEffectiveThreshold(4, 0.0f), 0.001f);
        assertEquals(24.0f, ShakeService.getEffectiveThreshold(4, Float.NaN), 0.001f);
    }

    @Test
    public void getEffectiveThreshold_narrowSensor_rescalesDistinctlyBelowCeiling() {
        float sensorMax = 19.6f; // ~2g accelerometer
        float maxUsable = sensorMax * 0.90f;

        float firm = ShakeService.getEffectiveThreshold(0, sensorMax);
        float mid = ShakeService.getEffectiveThreshold(4, sensorMax);
        float light = ShakeService.getEffectiveThreshold(9, sensorMax);

        assertEquals(maxUsable, firm, 0.001f);
        assertTrue(firm > mid && mid > light);
        assertTrue(light > 0f);
    }

    @Test
    public void getEffectiveThreshold_outOfBoundsIndex_clampsSafely() {
        assertEquals(44.0f, ShakeService.getEffectiveThreshold(-5, 100.0f), 0.001f);
        assertEquals(7.5f, ShakeService.getEffectiveThreshold(99, 100.0f), 0.001f);
    }
}
