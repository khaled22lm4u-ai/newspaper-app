package sa.phantom.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class SmartNavTest {
    private static final long DAY = 86_400_000L;
    // Calendar.DAY_OF_WEEK: SUNDAY=1 … FRIDAY=6, SATURDAY=7
    private static final int SUN = 1, MON = 2, FRI = 6;

    @Test public void voiceHomeWorkParkingFuel() {
        assertEquals(SmartNav.Kind.HOME, SmartNav.parseVoice("خذني البيت", null).kind);
        assertEquals(SmartNav.Kind.HOME, SmartNav.parseVoice("ودّيني المنزل", null).kind);
        assertEquals(SmartNav.Kind.WORK, SmartNav.parseVoice("ودني الدوام", null).kind);
        assertEquals(SmartNav.Kind.WORK, SmartNav.parseVoice("أبي أروح الشغل", null).kind);
        assertEquals(SmartNav.Kind.PARKING, SmartNav.parseVoice("وين سيارتي؟", null).kind);
        assertEquals(SmartNav.Kind.FUEL, SmartNav.parseVoice("أقرب بنزين", null).kind);
    }

    @Test public void voiceFavoriteMatchesNormalisedArabic() {
        SmartNav.Command c = SmartNav.parseVoice("خذني بيت أهلي", Arrays.asList("النادي", "بيت أهلي"));
        assertEquals(SmartNav.Kind.FAVORITE, c.kind);
        assertEquals("بيت أهلي", c.text);
        // ة / ه and أ / ا variants
        assertEquals(SmartNav.Kind.FAVORITE, SmartNav.parseVoice("روح المدرسه", Arrays.asList("المدرسة")).kind);
    }

    @Test public void voiceFreeTextStripsCommandWords() {
        SmartNav.Command c = SmartNav.parseVoice("خذني إلى مطار الملك خالد", null);
        assertEquals(SmartNav.Kind.PLACE, c.kind);
        assertEquals("مطار الملك خالد", c.text);
        assertEquals("حديقة السلام", SmartNav.parseVoice("حديقة السلام", null).text);
        // Place names that merely contain "station" are not hijacked as fuel
        assertEquals(SmartNav.Kind.PLACE, SmartNav.parseVoice("محطة القطار", null).kind);
        assertEquals(SmartNav.Kind.PLACE, SmartNav.parseVoice("بيت الشاورما", null).kind);
    }

    @Test public void learnsCommuteAndSuggestsByTimeSlot() {
        List<SmartNav.Entry> h = new ArrayList<>();
        long t = 1_700_000_000_000L;
        for (int d = 0; d < 4; d++) {
            SmartNav.record(h, "العمل", "24.70,46.60", t + d * DAY, 7, MON);
            SmartNav.record(h, "المنزل", "24.80,46.70", t + d * DAY, 18, MON);
        }
        SmartNav.record(h, "مطعم", "مطعم البيك", t, 13, MON);
        assertEquals("العمل", SmartNav.suggest(h, t + 5 * DAY, 8, SUN).name);
        assertEquals("المنزل", SmartNav.suggest(h, t + 5 * DAY, 19, SUN).name);
        assertNull("one-off trip is not suggested", SmartNav.suggest(h, t + 5 * DAY, 13, MON));
        assertNull("weekend is learned separately", SmartNav.suggest(h, t + 5 * DAY, 8, FRI));
    }

    @Test public void historyMergesDuplicatesAndPersists() {
        List<SmartNav.Entry> h = new ArrayList<>();
        SmartNav.record(h, null, "مكة", 1, 10, MON);
        SmartNav.record(h, "الحرم", "مكه", 2, 10, MON); // normalised duplicate
        assertEquals(1, h.size());
        assertEquals(2, h.get(0).count);
        assertEquals("الحرم", h.get(0).name);
        for (int k = 0; k < 30; k++) SmartNav.record(h, null, "مكان " + k, k, 10, MON);
        assertEquals(SmartNav.MAX_HISTORY, h.size());
        List<SmartNav.Entry> r = SmartNav.parse(SmartNav.write(h));
        assertEquals(h.size(), r.size());
        assertEquals(h.get(0).query, r.get(0).query);
        assertEquals(0, SmartNav.parse("{bad").size());
    }

    @Test public void saudiWeekendBuckets() {
        assertTrue(SmartNav.weekend(FRI));
        assertTrue(SmartNav.weekend(7));
        assertTrue(!SmartNav.weekend(SUN));
        assertEquals(1, SmartNav.bucket(8, SUN));
        assertEquals(5, SmartNav.bucket(8, FRI));
    }

    @Test public void routeAvoidParameter() {
        assertEquals("google.navigation:q=24.700000,46.600000&mode=d&avoid=th", NavQuery.navigationUri("24.7,46.6", "ht"));
        assertEquals("google.navigation:q=24.700000,46.600000&mode=d", NavQuery.navigationUri("24.7,46.6", "xyz"));
    }

    @Test public void launcherCommandsInGulfArabic() {
        assertEquals(SmartNav.Kind.VOLUME_UP, SmartNav.parseVoice("ارفع الصوت", null).kind);
        assertEquals(SmartNav.Kind.VOLUME_DOWN, SmartNav.parseVoice("نزّل الصوت شوي", null).kind);
        assertEquals(SmartNav.Kind.PAUSE, SmartNav.parseVoice("وقف الصوت", null).kind);
        assertEquals(SmartNav.Kind.PLAY, SmartNav.parseVoice("شغّل الصوت", null).kind);
        assertEquals(SmartNav.Kind.NEXT, SmartNav.parseVoice("الأغنية اللي بعدها", null).kind);
        assertEquals(SmartNav.Kind.PREVIOUS, SmartNav.parseVoice("اللي قبلها", null).kind);
        assertEquals(SmartNav.Kind.OPEN_MAPS, SmartNav.parseVoice("افتح الخرائط", null).kind);
        assertEquals(SmartNav.Kind.OPEN_APPS, SmartNav.parseVoice("افتح التطبيقات", null).kind);
        assertEquals(SmartNav.Kind.NIGHT_MODE, SmartNav.parseVoice("فعّل الوضع الليلي", null).kind);
        assertEquals(SmartNav.Kind.DAY_MODE, SmartNav.parseVoice("الوضع النهاري", null).kind);
        // Navigation phrases still win where they should
        assertEquals(SmartNav.Kind.PARKING, SmartNav.parseVoice("وين وقفت السيارة", null).kind);
        assertEquals(SmartNav.Kind.HOME, SmartNav.parseVoice("ودني البيت", null).kind);
        // A place whose name merely contains "الصوت" is still a destination
        SmartNav.Command c = SmartNav.parseVoice("خذني مطعم الصوت الذهبي", null);
        assertEquals(SmartNav.Kind.PLACE, c.kind);
        assertEquals("مطعم الصوت الذهبي", c.text);
    }
}
