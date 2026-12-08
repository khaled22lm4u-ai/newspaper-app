package sa.phantom.drive;

/**
 * Splits driving into trips from the Drive Safety Manager's moving/stopped state and the
 * running trip computer. A trip ends after 3 minutes stopped; when PHANTOM stops receiving
 * GPS (e.g. a full-screen navigation app is in front) the trip is closed as "partial"
 * instead of inventing the missing part.
 */
public final class TripSegmenter {
    public static final long END_AFTER_STOP_MS = 180_000;
    public static final double MIN_TRIP_KM = 0.2;

    /** A finished trip. */
    public static final class Trip {
        public final long start, end, movingMs;
        public final double km;
        public final boolean partial;
        public Trip(long start, long end, double km, long movingMs, boolean partial) {
            this.start = start; this.end = end; this.km = km; this.movingMs = movingMs; this.partial = partial;
        }
    }

    private boolean active;
    private long start, stoppedSince = -1;
    private double km0;
    private long ms0;
    private double lastKm;
    private long lastMs;

    public boolean active() { return active; }

    /** Time the car has been stopped inside an active trip, or -1. */
    public long stoppedSince() { return stoppedSince; }

    /**
     * @param moving  Safety Manager verdict
     * @param now     wall-clock ms
     * @param km      TripComputer.km() now
     * @param movingMs TripComputer.movingMs() now
     * @return a finished trip, or null
     */
    public Trip update(boolean moving, long now, double km, long movingMs) {
        lastKm = km; lastMs = movingMs;
        if (moving) {
            stoppedSince = -1;
            if (!active) { active = true; start = now; km0 = km; ms0 = movingMs; }
            return null;
        }
        if (!active) return null;
        if (stoppedSince < 0) stoppedSince = now;
        if (now - stoppedSince >= END_AFTER_STOP_MS) return finish(stoppedSince, false);
        return null;
    }

    /** PHANTOM stops receiving GPS: close the open trip as partial (if it is meaningful). */
    public Trip flush(long now) {
        if (!active) return null;
        return finish(stoppedSince >= 0 ? stoppedSince : now, true);
    }

    private Trip finish(long end, boolean partial) {
        active = false;
        stoppedSince = -1;
        double d = Math.max(0, lastKm - km0);
        long m = Math.max(0, lastMs - ms0);
        if (d < MIN_TRIP_KM) return null; // manoeuvring in a car park is not a trip
        return new Trip(start, end, d, m, partial);
    }
}
