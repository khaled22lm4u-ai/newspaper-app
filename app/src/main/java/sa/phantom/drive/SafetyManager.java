package sa.phantom.drive;

/**
 * Drive Safety Manager — decides whether distracting features (typing, theme editing,
 * complex settings, history browsing) must be locked. Pure Java so it is unit-tested.
 *
 * Rules:
 *  - Hysteresis: MOVING needs 2 consecutive reliable fixes above 3.0 m/s (≈11 km/h);
 *    back to STOPPED needs ≥5 s of reliable fixes below 1.0 m/s (≈3.6 km/h).
 *  - A fix is "reliable" only if it carries a speed, its accuracy is ≤ 50 m and it is fresh.
 *  - Missing/unreliable speed never proves the car is stopped: the last state is kept.
 *  - Signal lost while MOVING stays locked for 2 minutes (tunnels, parking garages),
 *    then unlocks so the screen cannot stay locked forever without GPS.
 *  - Before the first reliable fix since start the car is treated as parked
 *    (otherwise settings would be unreachable indoors / without a GPS antenna).
 *
 * Not a certified automotive safety system — an assistance feature only.
 */
public final class SafetyManager {
    public enum State { STOPPED, MOVING }

    public static final float MOVE_MPS = 3.0f, STOP_MPS = 1.0f, MAX_ACCURACY_M = 50f;
    public static final long STOP_HOLD_MS = 5_000, LOST_SIGNAL_UNLOCK_MS = 120_000;
    public static final int MOVE_CONFIRM_FIXES = 2;

    private State state = State.STOPPED;
    private int fastFixes;
    private long slowSince = -1;
    private long lastReliableAt = -1;

    public State state() { return state; }

    /** True when distracting interactions must be blocked. */
    public boolean locked(long now) {
        if (state != State.MOVING) return false;
        if (lastReliableAt >= 0 && now - lastReliableAt > LOST_SIGNAL_UNLOCK_MS) {
            reset();
            return false;
        }
        return true;
    }

    /**
     * @param hasSpeed  whether the fix carries a speed value
     * @param speedMps  speed in m/s (ignored when !hasSpeed)
     * @param accuracyM horizontal accuracy in metres, or ≤0 when unknown
     * @param now       monotonic clock in ms (SystemClock.elapsedRealtime)
     */
    public State onFix(boolean hasSpeed, float speedMps, float accuracyM, long now) {
        boolean reliable = hasSpeed && accuracyM > 0 && accuracyM <= MAX_ACCURACY_M && speedMps >= 0;
        if (!reliable) return state; // unknown speed never proves we stopped
        lastReliableAt = now;
        if (speedMps > MOVE_MPS) {
            slowSince = -1;
            if (++fastFixes >= MOVE_CONFIRM_FIXES) state = State.MOVING;
        } else {
            fastFixes = 0;
            if (speedMps < STOP_MPS) {
                if (slowSince < 0) slowSince = now;
                if (now - slowSince >= STOP_HOLD_MS) state = State.STOPPED;
            } else {
                slowSince = -1; // between thresholds: keep current state
            }
        }
        return state;
    }

    private void reset() {
        state = State.STOPPED;
        fastFixes = 0;
        slowSince = -1;
    }
}
