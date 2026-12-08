package sa.phantom.drive;

/**
 * The same PHANTOM dashboard, but as a normal (non-HOME) task so Android can place it in
 * one half of split-screen with Google Maps in the other half. Android never allows the
 * HOME activity itself to be split, which is why this separate window exists.
 */
public class DriveActivity extends MainActivity {
    @Override
    protected boolean isSplitHost() { return true; }
}
