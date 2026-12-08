package sa.phantom.drive;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Resettable trip computer fed only by real GPS fixes (no simulated values).
 * Distance counts only reliable, plausible movement so GPS jitter while parked is ignored.
 * Values are estimates from GPS, not the vehicle's certified odometer.
 */
public final class TripComputer {
    public static final float MAX_ACCURACY_M = 30f, MIN_MOVING_MPS = 1.0f, MAX_PLAUSIBLE_MPS = 70f;
    public static final long MAX_GAP_MS = 30_000;

    private double distanceM;
    private long movingMs;
    private long startedWallMs;
    private double lastLat, lastLng;
    private long lastT = -1;

    public TripComputer(long nowWallMs) { startedWallMs = nowWallMs; }

    public void reset(long nowWallMs) {
        distanceM = 0; movingMs = 0; lastT = -1; startedWallMs = nowWallMs;
    }

    /** @param t monotonic time in ms (SystemClock.elapsedRealtime) */
    public void onFix(double lat, double lng, boolean hasSpeed, float speedMps, float accuracyM, long t) {
        if (accuracyM <= 0 || accuracyM > MAX_ACCURACY_M) return; // unreliable: neither counted nor used as anchor
        if (lastT >= 0) {
            long dt = t - lastT;
            if (dt > 0 && dt <= MAX_GAP_MS) {
                double d = haversine(lastLat, lastLng, lat, lng);
                double implied = d / (dt / 1000.0);
                boolean moving = hasSpeed ? speedMps >= MIN_MOVING_MPS : implied >= MIN_MOVING_MPS;
                if (moving && implied <= MAX_PLAUSIBLE_MPS) {
                    distanceM += d;
                    movingMs += dt;
                }
            }
        }
        lastLat = lat; lastLng = lng; lastT = t;
    }

    public double km() { return distanceM / 1000.0; }

    public long movingMs() { return movingMs; }

    public long startedWallMs() { return startedWallMs; }

    /** Average moving speed in km/h, or NaN until at least one minute of movement. */
    public double avgKmh() { return movingMs < 60_000 ? Double.NaN : distanceM / 1000.0 / (movingMs / 3_600_000.0); }

    // ------------------------------------------------------------------ persistence
    public String toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("d", distanceM);
        m.put("m", movingMs);
        m.put("s", startedWallMs);
        return MiniJson.write(m);
    }

    @SuppressWarnings("unchecked")
    public static TripComputer fromJson(String json, long nowWallMs) {
        TripComputer t = new TripComputer(nowWallMs);
        try {
            Object o = MiniJson.parse(json);
            if (o instanceof Map) {
                Map<String, Object> m = (Map<String, Object>) o;
                if (m.get("d") instanceof Number) t.distanceM = Math.max(0, ((Number) m.get("d")).doubleValue());
                if (m.get("m") instanceof Number) t.movingMs = Math.max(0, ((Number) m.get("m")).longValue());
                if (m.get("s") instanceof Number) t.startedWallMs = ((Number) m.get("s")).longValue();
            }
        } catch (IllegalArgumentException ignored) { }
        return t;
    }

    // ------------------------------------------------------------------ helpers
    public static double haversine(double lat1, double lng1, double lat2, double lng2) {
        double r = 6_371_000;
        double dLat = Math.toRadians(lat2 - lat1), dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    private static final String[] COMPASS = {"شمال", "شمال شرق", "شرق", "جنوب شرق", "جنوب", "جنوب غرب", "غرب", "شمال غرب"};

    /** Arabic 8-point compass direction for a bearing in degrees. */
    public static String compassAr(float bearing) {
        float b = ((bearing % 360) + 360) % 360;
        return COMPASS[Math.round(b / 45f) % 8];
    }

    /** 0 = none/stale … 3 = excellent. */
    public static int gpsQuality(float accuracyM, long ageMs) {
        if (ageMs > 12_000 || accuracyM <= 0) return 0;
        return accuracyM <= 10 ? 3 : accuracyM <= 25 ? 2 : accuracyM <= 50 ? 1 : 0;
    }

    /** "1:05" or "1:02:05". */
    public static String duration(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) : String.format(Locale.ROOT, "%d:%02d", m, sec);
    }
}
