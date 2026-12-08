package sa.phantom.drive;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class MediaMathTest {
    @Test public void picksPlayingPreferredFirst() {
        assertEquals(2, MediaMath.pick(Arrays.asList("a", "spotify", "spotify2"), Arrays.asList(true, false, true), "spotify2"));
        assertEquals(0, MediaMath.pick(Arrays.asList("a", "spotify"), Arrays.asList(true, false), "spotify"));
        assertEquals(1, MediaMath.pick(Arrays.asList("a", "spotify"), Arrays.asList(false, false), "spotify"));
        assertEquals(0, MediaMath.pick(Arrays.asList("a", "b"), Arrays.asList(false, false), ""));
        assertEquals(-1, MediaMath.pick(Collections.<String>emptyList(), Collections.<Boolean>emptyList(), "x"));
    }

    @Test public void positionAdvancesOnlyWhilePlaying() {
        assertEquals(15_000, MediaMath.position(10_000, 1_000, 1f, 200_000, 6_000));
        assertEquals(10_000, MediaMath.position(10_000, 1_000, 0f, 200_000, 6_000));
        assertEquals(200_000, MediaMath.position(199_000, 1_000, 1f, 200_000, 9_000));
        assertEquals(0, MediaMath.position(-1, 1_000, 1f, 200_000, 9_000));
        assertEquals(500, MediaMath.permille(100_000, 200_000));
        assertEquals(0, MediaMath.permille(100_000, 0));
    }
}
