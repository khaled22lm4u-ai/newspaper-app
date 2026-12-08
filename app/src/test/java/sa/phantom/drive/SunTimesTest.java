package sa.phantom.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SunTimesTest {

    @Test public void riyadhDecember() {
        // Riyadh, 8 Dec (day 342), UTC+3: solar noon ≈ 11:45, day length ≈ 10h38m
        // → sunrise ≈ 06:26, sunset ≈ 17:05.
        double[] rs = SunTimes.compute(342, 24.71, 46.68, 3);
        assertNotNull(rs);
        assertEquals(6.43, rs[0], 0.1);
        assertEquals(17.08, rs[1], 0.1);
    }

    @Test public void jeddahJune() {
        // Jeddah, 21 Jun (day 172), UTC+3. ≈ 05:39 / 19:06.
        double[] rs = SunTimes.compute(172, 21.49, 39.19, 3);
        assertEquals(5.65, rs[0], 0.15);
        assertEquals(19.10, rs[1], 0.15);
    }

    @Test public void polarNightReturnsNull() {
        assertNull(SunTimes.compute(355, 80, 0, 0));
    }

    @Test public void modes() {
        double[] rs = {6.5, 17.2};
        assertTrue(SunTimes.isDay(SunTimes.AUTO, 12, rs));
        assertFalse(SunTimes.isDay(SunTimes.AUTO, 5.9, rs));
        assertFalse(SunTimes.isDay(SunTimes.AUTO, 17.5, rs));
        assertTrue(SunTimes.isDay(SunTimes.DAY, 23, rs));
        assertFalse(SunTimes.isDay(SunTimes.NIGHT, 12, rs));
        assertTrue("fallback 6-18", SunTimes.isDay(SunTimes.AUTO, 17.9, null));
        assertFalse(SunTimes.isDay(SunTimes.AUTO, 18.0, null));
    }
}
