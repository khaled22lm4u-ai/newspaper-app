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

    @Test public void coordinatesFromPastedLinks() {
        assertArrayEquals(new double[]{24.7136, 46.6753},
                NavQuery.coordsFromLink("https://www.google.com/maps/place/x/@24.7136,46.6753,15z/data=!3m1"), 1e-9);
        assertArrayEquals(new double[]{21.4225, 39.8262},
                NavQuery.coordsFromLink("https://www.google.com/maps/place/Kaaba/@21.4,39.8,17z/data=!4m6!3m5!3d21.4225!4d39.8262"), 1e-9);
        assertArrayEquals(new double[]{26.4207, 50.0888},
                NavQuery.coordsFromLink("https://www.google.com/maps/search/?api=1&query=26.4207,50.0888"), 1e-9);
        assertArrayEquals(new double[]{24.5, 46.5}, NavQuery.coordsFromLink("geo:24.5,46.5?q=24.5,46.5"), 1e-9);
        assertArrayEquals(new double[]{24.1, 46.2}, NavQuery.coordsFromLink("https://waze.com/ul?ll=24.1%2C46.2&navigate=yes"), 1e-9);
        assertArrayEquals(new double[]{24.7, 46.6}, NavQuery.coordsFromLink(" 24.7, 46.6 "), 1e-9);
        assertNull(NavQuery.coordsFromLink("https://maps.app.goo.gl/AbCdEf123"));
        assertNull(NavQuery.coordsFromLink("مطعم البيك"));
        assertNull(NavQuery.coordsFromLink(null));
    }

    @Test public void googleShortLinksRecognised() {
        assertTrue(NavQuery.isGoogleMapsLink("https://maps.app.goo.gl/AbCdEf123"));
        assertTrue(NavQuery.isGoogleMapsLink("https://www.google.com.sa/maps/place/x"));
        assertTrue(!NavQuery.isGoogleMapsLink("https://example.com/maps"));
    }

    @Test public void zoomFollowsSpeed() {
        assertTrue(NavQuery.zoomForSpeed(10) > NavQuery.zoomForSpeed(50));
        assertTrue(NavQuery.zoomForSpeed(50) > NavQuery.zoomForSpeed(100));
        assertTrue(NavQuery.zoomForSpeed(140) >= 13);
        assertEquals(16.5, NavQuery.zoomForSpeed(Float.NaN), 0);
    }
}
