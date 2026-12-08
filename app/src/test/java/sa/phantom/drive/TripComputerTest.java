package sa.phantom.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TripComputerTest {
    // ~0.00009 deg latitude ≈ 10 m
    private static final double STEP = 0.00009;

    @Test public void countsRealMovement() {
        TripComputer t = new TripComputer(0);
        for (int k = 0; k <= 100; k++) t.onFix(24.7 + k * STEP * 1.5, 46.6, true, 15, 8, k * 1000L); // ~15 m/s
        assertEquals(1.5, t.km(), 0.05);
        assertEquals(100_000, t.movingMs());
        assertEquals(54, t.avgKmh(), 2);
    }

    @Test public void ignoresJitterWhileParked() {
        TripComputer t = new TripComputer(0);
        for (int k = 0; k < 200; k++) t.onFix(24.7 + (k % 2) * STEP * 0.5, 46.6, true, 0.2f, 12, k * 1000L);
        assertEquals(0, t.km(), 1e-9);
        assertTrue(Double.isNaN(t.avgKmh()));
    }

    @Test public void ignoresInaccurateFixesAndJumps() {
        TripComputer t = new TripComputer(0);
        t.onFix(24.7, 46.6, true, 15, 8, 0);
        t.onFix(24.8, 46.6, true, 15, 200, 1000);        // bad accuracy: skipped
        t.onFix(25.7, 46.6, true, 15, 8, 2000);           // 111 km in 2 s: implausible
        assertEquals(0, t.km(), 1e-9);
        t.onFix(25.7 + STEP, 46.6, true, 15, 8, 3000);    // resumes from new anchor
        assertEquals(0.01, t.km(), 0.002);
    }

    @Test public void signalGapDoesNotAddDistance() {
        TripComputer t = new TripComputer(0);
        t.onFix(24.7, 46.6, true, 15, 8, 0);
        t.onFix(24.71, 46.6, true, 15, 8, 120_000);       // 2-minute gap (tunnel)
        assertEquals(0, t.km(), 1e-9);
    }

    @Test public void persistsAndResets() {
        TripComputer t = new TripComputer(5);
        for (int k = 0; k <= 10; k++) t.onFix(24.7 + k * STEP, 46.6, true, 10, 8, k * 1000L);
        TripComputer r = TripComputer.fromJson(t.toJson(), 99);
        assertEquals(t.km(), r.km(), 1e-9);
        assertEquals(t.movingMs(), r.movingMs());
        assertEquals(5, r.startedWallMs());
        r.reset(1000);
        assertEquals(0, r.km(), 0);
        assertEquals(1000, r.startedWallMs());
        assertEquals(0, TripComputer.fromJson("{broken", 7).km(), 0);
    }

    @Test public void compassAndQualityAndDuration() {
        assertEquals("شمال", TripComputer.compassAr(359));
        assertEquals("شرق", TripComputer.compassAr(92));
        assertEquals("جنوب غرب", TripComputer.compassAr(-135));
        assertEquals(3, TripComputer.gpsQuality(6, 1000));
        assertEquals(1, TripComputer.gpsQuality(40, 1000));
        assertEquals(0, TripComputer.gpsQuality(6, 20_000));
        assertEquals("1:05", TripComputer.duration(65_000));
        assertEquals("1:02:05", TripComputer.duration(3_725_000));
    }
}
