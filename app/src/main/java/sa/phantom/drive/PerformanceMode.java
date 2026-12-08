package sa.phantom.drive;

/**
 * Phantom Performance Engine profiles. BALANCED is the default; ULTRA is never default.
 * Every visual extra is tied to a profile so weak head units can turn it off in one place.
 */
public enum PerformanceMode {
    //      label        gpsMs  map    motion  mapPitch ambient
    ECO     ("اقتصادي",  3000,  false, false,  0,       false),
    BALANCED("متوازن",   1000,  true,  true,   0,       true),
    ULTRA   ("فائق",     1000,  true,  true,   45,      true);

    public final String ar;
    /** GPS update interval. */
    public final long gpsIntervalMs;
    /** Live MapLibre map on the home screen. */
    public final boolean liveMap;
    /** Short UI animations (press feedback, card fade-in, day/night cross-fade). */
    public final boolean motion;
    /** Map camera tilt in degrees while following the car (0 = flat 2D). */
    public final double mapPitch;
    /** Subtle ambient gradient on cards and outlines. */
    public final boolean ambient;

    PerformanceMode(String ar, long gpsIntervalMs, boolean liveMap, boolean motion, double mapPitch, boolean ambient) {
        this.ar = ar; this.gpsIntervalMs = gpsIntervalMs; this.liveMap = liveMap;
        this.motion = motion; this.mapPitch = mapPitch; this.ambient = ambient;
    }

    /** Stored as an int preference; anything unknown falls back to BALANCED. */
    public static PerformanceMode fromIndex(int i) {
        PerformanceMode[] v = values();
        return i >= 0 && i < v.length ? v[i] : BALANCED;
    }

    /**
     * Default for a device: ECO when the platform flags low RAM or ≤2.2 GB total,
     * otherwise BALANCED. Never ULTRA by default.
     */
    public static PerformanceMode defaultFor(boolean lowRamFlag, long totalMemBytes) {
        return lowRamFlag || totalMemBytes > 0 && totalMemBytes <= 2_200_000_000L ? ECO : BALANCED;
    }
}
