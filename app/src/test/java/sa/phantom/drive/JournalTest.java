package sa.phantom.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

import org.junit.Test;

public class JournalTest {
    private static final long MIN = 60_000;

    @Test public void tripEndsAfterThreeMinutesStopped() {
        TripSegmenter s = new TripSegmenter();
        assertNull(s.update(true, 0, 0, 0));
        assertNull(s.update(true, 10 * MIN, 8, 9 * MIN));
        assertNull(s.update(false, 11 * MIN, 8.2, 10 * MIN));          // red light…
        assertNull(s.update(false, 13 * MIN, 8.2, 10 * MIN));          // < 3 min
        assertNull(s.update(true, 13 * MIN + 1, 8.2, 10 * MIN));       // moves again: same trip
        assertNull(s.update(false, 20 * MIN, 12, 16 * MIN));
        TripSegmenter.Trip t = s.update(false, 23 * MIN, 12, 16 * MIN);
        assertNotNull(t);
        assertEquals(0, t.start);
        assertEquals(20 * MIN, t.end);                                  // ends when it stopped
        assertEquals(12, t.km, 1e-9);
        assertFalse(t.partial);
        assertFalse(s.active());
    }

    @Test public void shortManoeuvresAreNotTrips() {
        TripSegmenter s = new TripSegmenter();
        s.update(true, 0, 0, 0);
        s.update(true, MIN, 0.1, MIN);
        assertNull(s.update(false, 5 * MIN, 0.1, MIN));
    }

    @Test public void flushGivesPartialTrip() {
        TripSegmenter s = new TripSegmenter();
        s.update(true, 0, 3, 0);
        s.update(true, 5 * MIN, 7, 5 * MIN);
        TripSegmenter.Trip t = s.flush(6 * MIN);
        assertTrue(t.partial);
        assertEquals(4, t.km, 1e-9);
        assertNull(s.flush(7 * MIN));
    }

    @Test public void totalsAndCsv() {
        TimeZone tz = TimeZone.getTimeZone("Asia/Riyadh");
        Calendar c = Calendar.getInstance(tz);
        c.set(2026, Calendar.DECEMBER, 8, 9, 0, 0); // Tuesday
        long tue = c.getTimeInMillis();
        long week = JournalMath.weekStart(tue, tz);
        c.setTimeInMillis(week);
        assertEquals(Calendar.SATURDAY, c.get(Calendar.DAY_OF_WEEK));
        assertEquals(5, c.get(Calendar.DAY_OF_MONTH)); // Saturday 5 Dec 2026
        List<TripSegmenter.Trip> l = new ArrayList<>();
        l.add(new TripSegmenter.Trip(tue, tue + 30 * MIN, 25, 30 * MIN, false));
        l.add(new TripSegmenter.Trip(week - 1, week + 10 * MIN, 5, 10 * MIN, true));   // previous week
        JournalMath.Totals w = JournalMath.totals(l, week);
        assertEquals(1, w.trips);
        assertEquals(50, w.avgKmh(), 0.01);
        assertEquals(2, JournalMath.totals(l, JournalMath.monthStart(tue, tz) - 40L * 24 * 60 * MIN).trips);
        String csv = JournalMath.csv(l, tz);
        assertTrue(csv.startsWith("﻿"));
        assertTrue(csv.contains("2026-12-08,09:00,09:30,30,25.00,50,لا"));
        assertEquals(3, csv.trim().split("\n").length);
    }

    @Test public void parkingSpotPersistsAndMigrates() {
        ParkingSpot p = new ParkingSpot(24.7136, 46.6753, 1000, "الدور الثاني B4", 8, true);
        ParkingSpot r = ParkingSpot.parse(p.toJson());
        assertEquals(24.7136, r.lat, 1e-9);
        assertEquals("الدور الثاني B4", r.note);
        assertTrue(r.auto);
        ParkingSpot legacy = ParkingSpot.parse("24.500000,46.600000");   // 0.2–0.9 format
        assertEquals(46.6, legacy.lng, 1e-9);
        assertNull(ParkingSpot.parse("{\"lat\":999,\"lng\":1}"));
        assertNull(ParkingSpot.parse(""));
        assertEquals("منذ 5 دقيقة", ParkingSpot.ago(0 + 1, 5 * MIN + 1));
        assertEquals("منذ 2 ساعة", ParkingSpot.ago(1, 2 * 60 * MIN + 1));
        assertEquals("", ParkingSpot.ago(0, 5));
    }
}
