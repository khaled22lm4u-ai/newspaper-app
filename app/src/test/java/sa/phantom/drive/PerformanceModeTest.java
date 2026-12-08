package sa.phantom.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PerformanceModeTest {
    @Test public void defaults() {
        assertEquals(PerformanceMode.ECO, PerformanceMode.defaultFor(true, 8_000_000_000L));
        assertEquals(PerformanceMode.ECO, PerformanceMode.defaultFor(false, 2_000_000_000L));
        assertEquals(PerformanceMode.BALANCED, PerformanceMode.defaultFor(false, 4_000_000_000L));
        assertEquals(PerformanceMode.BALANCED, PerformanceMode.defaultFor(false, 0));
    }

    @Test public void ecoTurnsOffHeavyExtras() {
        assertFalse(PerformanceMode.ECO.liveMap);
        assertFalse(PerformanceMode.ECO.motion);
        assertTrue(PerformanceMode.ECO.gpsIntervalMs > PerformanceMode.BALANCED.gpsIntervalMs);
        assertEquals(0, PerformanceMode.BALANCED.mapPitch, 0);
        assertTrue(PerformanceMode.ULTRA.mapPitch > 0);
    }

    @Test public void unknownIndexIsBalanced() {
        assertEquals(PerformanceMode.BALANCED, PerformanceMode.fromIndex(-1));
        assertEquals(PerformanceMode.BALANCED, PerformanceMode.fromIndex(9));
        assertEquals(PerformanceMode.ULTRA, PerformanceMode.fromIndex(2));
    }
}
