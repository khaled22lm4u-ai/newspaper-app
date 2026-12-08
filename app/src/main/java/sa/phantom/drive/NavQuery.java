package sa.phantom.drive;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the official, key-free Google Maps intent URIs
 * (https://developers.google.com/maps/documentation/urls/android-intents)
 * and the cross-platform Maps URLs used as a browser fallback.
 * Pure Java so encoding of Arabic text and coordinates is unit-tested.
 */
public final class NavQuery {
    public static final String MAPS_PACKAGE = "com.google.android.apps.maps";
    private static final Pattern COORDS = Pattern.compile("^\\s*(-?\\d{1,2}(?:\\.\\d+)?)\\s*[,،]\\s*(-?\\d{1,3}(?:\\.\\d+)?)\\s*$");

    private NavQuery() {}

    /** Returns {lat, lng} if q is a valid "lat,lng" pair (Arabic comma accepted), else null. */
    public static double[] coords(String q) {
        if (q == null) return null;
        Matcher m = COORDS.matcher(toWesternDigits(q));
        if (!m.matches()) return null;
        double lat = Double.parseDouble(m.group(1)), lng = Double.parseDouble(m.group(2));
        if (lat < -90 || lat > 90 || lng < -180 || lng > 180) return null;
        return new double[]{lat, lng};
    }

    /** Converts Arabic-Indic and Eastern Arabic-Indic digits and the Arabic decimal separator. */
    public static String toWesternDigits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (c >= '٠' && c <= '٩') b.append((char) ('0' + c - '٠'));
            else if (c >= '۰' && c <= '۹') b.append((char) ('0' + c - '۰'));
            else if (c == '٫') b.append('.');
            else b.append(c);
        }
        return b.toString();
    }

    /** RFC 3986 percent-encoding (space -> %20), UTF-8. */
    public static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("%7E", "~").replace("*", "%2A");
        } catch (UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    private static String fmt(double v) { return String.format(Locale.ROOT, "%.6f", v); }

    private static String target(String q) {
        double[] c = coords(q);
        return c != null ? fmt(c[0]) + "," + fmt(c[1]) : encode(q.trim());
    }

    /** Turn-by-turn driving navigation in the Google Maps app. */
    public static String navigationUri(String q) { return navigationUri(q, ""); }

    /**
     * @param avoid any of 't' (tolls), 'h' (highways), 'f' (ferries) — official Google Maps
     *              intent parameter; unknown letters are dropped.
     */
    public static String navigationUri(String q, String avoid) {
        StringBuilder a = new StringBuilder();
        if (avoid != null) for (char c : new char[]{'t', 'h', 'f'}) if (avoid.indexOf(c) >= 0) a.append(c);
        return "google.navigation:q=" + target(q) + "&mode=d" + (a.length() > 0 ? "&avoid=" + a : "");
    }

    /** Search / show a place in the Google Maps app. */
    public static String searchUri(String q) {
        double[] c = coords(q);
        if (c != null) return "geo:" + fmt(c[0]) + "," + fmt(c[1]) + "?q=" + fmt(c[0]) + "," + fmt(c[1]);
        return "geo:0,0?q=" + encode(q.trim());
    }

    // ------------------------------------------------------------------ other navigation apps
    public static final String ORGANIC_PACKAGE = "app.organicmaps", WAZE_PACKAGE = "com.waze";
    public static final String[] APP_PACKAGES = {MAPS_PACKAGE, ORGANIC_PACKAGE, WAZE_PACKAGE};
    public static final String[] APP_NAMES = {"Google Maps", "Organic Maps (خفيف ودون إنترنت)", "Waze"};

    /**
     * URI to hand a destination to the chosen navigation app.
     * Organic Maps and most offline navigators understand standard geo: URIs;
     * Waze uses its documented waze.com/ul deep link.
     */
    public static String appUri(String pkg, String q, boolean navigate, String avoid) {
        if (MAPS_PACKAGE.equals(pkg)) return navigate ? navigationUri(q, avoid) : searchUri(q);
        if (WAZE_PACKAGE.equals(pkg)) {
            double[] c = coords(q);
            String base = "https://waze.com/ul?" + (c != null ? "ll=" + fmt(c[0]) + "," + fmt(c[1]) : "q=" + encode(q.trim()));
            return base + (navigate ? "&navigate=yes" : "");
        }
        return searchUri(q);
    }

    // ------------------------------------------------------------------ links & map helpers
    private static final Pattern[] LINK_COORDS = {
            Pattern.compile("!3d(-?\\d+(?:\\.\\d+)?)!4d(-?\\d+(?:\\.\\d+)?)"),          // Google place data
            Pattern.compile("[?&](?:q|query|destination|daddr|ll)=(-?\\d+(?:\\.\\d+)?)(?:,|%2C)(-?\\d+(?:\\.\\d+)?)"),
            Pattern.compile("@(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)"),                 // Google @lat,lng,zoom
            Pattern.compile("^geo:(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)"),
            Pattern.compile("omaps\\.app/[^?]*\\?.*?[?&]?ll=(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)")};

    /**
     * Extracts coordinates from a pasted location link (Google Maps, geo:, Waze, Organic Maps)
     * or plain "lat,lng" text. Short links (maps.app.goo.gl) carry no coordinates → null.
     */
    public static double[] coordsFromLink(String text) {
        if (text == null) return null;
        String t = text.trim();
        double[] plain = coords(t);
        if (plain != null) return plain;
        for (Pattern p : LINK_COORDS) {
            Matcher m = p.matcher(t);
            if (m.find()) {
                double[] c = coords(m.group(1) + "," + m.group(2));
                if (c != null && !(c[0] == 0 && c[1] == 0)) return c;
            }
        }
        return null;
    }

    /** True for Google Maps web/short links that only Google Maps itself can resolve. */
    public static boolean isGoogleMapsLink(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(Locale.ROOT);
        return t.startsWith("https://maps.app.goo.gl/") || t.startsWith("https://goo.gl/maps/")
                || t.matches("https://(www\\.)?google\\.[a-z.]+/maps.*") || t.startsWith("https://maps.google.");
    }

    /** "lat,lng" with 6 decimals, the format every navigation app accepts. */
    public static String format(double lat, double lng) { return fmt(lat) + "," + fmt(lng); }

    /** Map zoom while following the car: closer in town, wider on highways. */
    public static double zoomForSpeed(float kmh) {
        if (kmh < 0 || Float.isNaN(kmh)) return 16.5;
        if (kmh < 30) return 16.5;
        if (kmh < 60) return 15.8;
        if (kmh < 90) return 15.0;
        if (kmh < 120) return 14.3;
        return 13.7;
    }

    /** Browser fallback when Google Maps isn't installed. */
    public static String webUrl(String q, boolean navigate) {
        if (q == null || q.trim().isEmpty()) return "https://www.google.com/maps";
        return navigate
                ? "https://www.google.com/maps/dir/?api=1&destination=" + target(q) + "&travelmode=driving"
                : "https://www.google.com/maps/search/?api=1&query=" + target(q);
    }
}
