package sa.phantom.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class AppListsTest {
    @Test public void recentIsBoundedAndDeduplicated() {
        List<String> r = new ArrayList<>();
        for (int k = 0; k < 12; k++) r = AppLists.touch(r, "app" + k);
        r = AppLists.touch(r, "app5");
        assertEquals(AppLists.MAX_RECENT, r.size());
        assertEquals("app5", r.get(0));
        assertEquals(1, r.stream().filter("app5"::equals).count());
    }

    @Test public void toggleAndPersist() {
        List<String> f = AppLists.toggle(new ArrayList<>(), "a/b", AppLists.MAX_FAV);
        assertEquals(Arrays.asList("a/b"), f);
        assertTrue(AppLists.toggle(f, "a/b", AppLists.MAX_FAV).isEmpty());
        assertEquals(f, AppLists.parse(AppLists.write(f), 10));
        assertTrue(AppLists.parse("{bad", 10).isEmpty());
        assertTrue(AppLists.parse("[1, true, null]", 10).isEmpty());
    }

    @Test public void arabicSearch() {
        assertTrue(AppLists.matches("الخرائط", "خرائط"));
        assertTrue(AppLists.matches("أنغامي", "انغامي"));
        assertTrue(AppLists.matches("Spotify", "spot"));
        assertFalse(AppLists.matches("Spotify", "waze"));
        assertTrue(AppLists.matches("Anything", " "));
    }
}
