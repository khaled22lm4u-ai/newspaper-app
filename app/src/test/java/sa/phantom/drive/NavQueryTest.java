package sa.phantom.drive;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class NavQueryTest {

    @Test public void arabicAddressIsPercentEncodedUtf8() throws Exception {
        String q = "حي النخيل، الرياض";
        String uri = NavQuery.navigationUri(q);
        assertTrue(uri, uri.startsWith("google.navigation:q="));
        assertTrue(uri, uri.endsWith("&mode=d"));
        assertTrue("no raw spaces", !uri.contains(" "));
        String enc = uri.substring("google.navigation:q=".length(), uri.length() - "&mode=d".length());
        assertEquals(q, URLDecoder.decode(enc, "UTF-8"));
    }

    @Test public void coordinatesStayNumeric() {
        assertEquals("google.navigation:q=24.713600,46.675300&mode=d", NavQuery.navigationUri("24.7136, 46.6753"));
        assertEquals("geo:21.422500,39.826200?q=21.422500,39.826200", NavQuery.searchUri("21.4225,39.8262"));
    }

    @Test public void arabicDigitsAndCommaAreAccepted() {
        assertArrayEquals(new double[]{24.5, 46.25}, NavQuery.coords("٢٤٫٥، ٤٦٫٢٥"), 1e-9);
    }

    @Test public void invalidCoordinatesTreatedAsText() {
        assertNull(NavQuery.coords("95,10"));
        assertNull(NavQuery.coords("24.7"));
        assertNull(NavQuery.coords("شارع 15, مخرج 9 الرياض"));
        assertTrue(NavQuery.navigationUri("95,10").contains("95%2C10"));
    }

    @Test public void webFallbackUsesOfficialMapsUrls() {
        assertEquals("https://www.google.com/maps", NavQuery.webUrl("", true));
        assertTrue(NavQuery.webUrl("مكة", true).startsWith("https://www.google.com/maps/dir/?api=1&destination=%D9%85"));
        assertTrue(NavQuery.webUrl("مكة", false).startsWith("https://www.google.com/maps/search/?api=1&query="));
    }

    @Test public void searchUriIsGeoScheme() {
        assertTrue(NavQuery.searchUri("محطات وقود").startsWith("geo:0,0?q=%D9%85"));
    }

    @Test public void favoritesRoundTripAndLimit() {
        List<Favorites.Item> l = new ArrayList<>();
        for (int k = 0; k < 20; k++) l.add(new Favorites.Item("مكان " + k, "24.0," + k));
        List<Favorites.Item> r = Favorites.parse(Favorites.write(l));
        assertEquals(Favorites.MAX, r.size());
        assertEquals("مكان 3", r.get(3).name);
        assertEquals(0, Favorites.parse("{corrupt").size());
        assertEquals(0, Favorites.parse(null).size());
    }

    @Test public void otherNavigationApps() {
        assertEquals("https://waze.com/ul?ll=24.700000,46.600000&navigate=yes",
                NavQuery.appUri(NavQuery.WAZE_PACKAGE, "24.7,46.6", true, ""));
        assertTrue(NavQuery.appUri(NavQuery.WAZE_PACKAGE, "مكة", false, "").startsWith("https://waze.com/ul?q=%D9%85"));
        assertEquals("geo:24.700000,46.600000?q=24.700000,46.600000",
                NavQuery.appUri(NavQuery.ORGANIC_PACKAGE, "24.7,46.6", true, ""));
        assertTrue(NavQuery.appUri(NavQuery.MAPS_PACKAGE, "24.7,46.6", true, "t").endsWith("&avoid=t"));
    }
}
