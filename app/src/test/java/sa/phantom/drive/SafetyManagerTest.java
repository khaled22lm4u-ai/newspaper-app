package sa.phantom.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SafetyManagerTest {
    private static final SafetyManager.State MOVING = SafetyManager.State.MOVING, STOPPED = SafetyManager.State.STOPPED;

    @Test public void startsParkedSoSettingsWorkIndoors() {
        SafetyManager s = new SafetyManager();
        assertFalse(s.locked(0));
    }

    @Test public void needsTwoFastFixesToLock() {
        SafetyManager s = new SafetyManager();
        assertEquals(STOPPED, s.onFix(true, 8, 10, 1000));
        assertEquals(MOVING, s.onFix(true, 8, 10, 2000));
        assertTrue(s.locked(2000));
    }

    @Test public void singleGlitchDoesNotLock() {
        SafetyManager s = new SafetyManager();
        s.onFix(true, 9, 10, 1000);
        s.onFix(true, 0.2f, 10, 2000);
        s.onFix(true, 9, 10, 3000);
        assertEquals(STOPPED, s.state());
    }

    @Test public void hysteresisAtTrafficLight() {
        SafetyManager s = new SafetyManager();
        s.onFix(true, 10, 8, 0);
        s.onFix(true, 10, 8, 1000);
        // slowing to 2 m/s (between thresholds) keeps the lock
        for (long t = 2000; t < 20000; t += 1000) s.onFix(true, 2f, 8, t);
        assertEquals(MOVING, s.state());
        // stopped < 5 s still locked
        s.onFix(true, 0.3f, 8, 21000);
        s.onFix(true, 0.3f, 8, 24000);
        assertEquals(MOVING, s.state());
        // ≥ 5 s stopped → unlocked
        s.onFix(true, 0.3f, 8, 26500);
        assertEquals(STOPPED, s.state());
    }

    @Test public void unreliableFixesNeverUnlock() {
        SafetyManager s = new SafetyManager();
        s.onFix(true, 10, 8, 0);
        s.onFix(true, 10, 8, 1000);
        for (long t = 2000; t < 60000; t += 1000) {
            s.onFix(false, 0, 8, t);       // no speed
            s.onFix(true, 0, 200, t);      // poor accuracy
            s.onFix(true, 0, 0, t);        // unknown accuracy
        }
        assertTrue(s.locked(60000));
    }

    @Test public void lostSignalUnlocksAfterTwoMinutes() {
        SafetyManager s = new SafetyManager();
        s.onFix(true, 10, 8, 0);
        s.onFix(true, 10, 8, 1000);
        assertTrue(s.locked(1000 + 60_000));
        assertFalse(s.locked(1000 + SafetyManager.LOST_SIGNAL_UNLOCK_MS + 1));
        assertEquals(STOPPED, s.state());
    }
}
