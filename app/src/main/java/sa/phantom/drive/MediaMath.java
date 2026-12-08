package sa.phantom.drive;

import java.util.List;

/** Pure helpers for the media center (session choice and live position). */
public final class MediaMath {
    private MediaMath() {}

    /**
     * Index of the session to show: a playing session from the preferred player first,
     * then any playing session, then the preferred player, then the system's top session.
     * Returns -1 when there are no sessions.
     */
    public static int pick(List<String> packages, List<Boolean> playing, String preferred) {
        int n = packages.size();
        if (n == 0) return -1;
        boolean hasPref = preferred != null && !preferred.isEmpty();
        for (int k = 0; k < n; k++) if (playing.get(k) && hasPref && preferred.equals(packages.get(k))) return k;
        for (int k = 0; k < n; k++) if (playing.get(k)) return k;
        if (hasPref) for (int k = 0; k < n; k++) if (preferred.equals(packages.get(k))) return k;
        return 0;
    }

    /**
     * Current playback position from a PlaybackState snapshot.
     * @param position   position reported at {@code updatedAt}
     * @param updatedAt  SystemClock.elapsedRealtime of the snapshot
     * @param speed      playback speed (0 when paused)
     * @param duration   track length, or ≤0 when unknown (no clamping then)
     */
    public static long position(long position, long updatedAt, float speed, long duration, long now) {
        if (position < 0) return 0;
        long p = speed > 0 && updatedAt > 0 ? position + (long) ((now - updatedAt) * speed) : position;
        if (p < 0) p = 0;
        return duration > 0 ? Math.min(p, duration) : p;
    }

    /** 0..1000 for a progress bar, 0 when duration is unknown. */
    public static int permille(long pos, long duration) {
        if (duration <= 0) return 0;
        return (int) Math.max(0, Math.min(1000, pos * 1000 / duration));
    }
}
