package sa.phantom.drive;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

/**
 * Phantom Media Center: reads now-playing data from active MediaSessions (Spotify,
 * YouTube Music, Anghami… when they publish one) and controls them. Requires the user to
 * enable PHANTOM's notification access; without it, callers fall back to AudioManager keys.
 * Factory radio / Bluetooth apps may not publish a MediaSession — nothing is assumed.
 */
final class MediaHub {
    interface Listener { void onMediaChanged(); }

    private final Context ctx;
    private final ComponentName component;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSessionManager msm;
    private MediaController controller;
    private boolean started;
    private String preferredPackage = "";

    // Snapshot of what is shown
    String title = "", artist = "", appName = "";
    Bitmap art;
    long duration;
    private long statePos, stateAt;
    private float stateSpeed;
    boolean playing;

    MediaHub(Context c, Listener l) {
        ctx = c.getApplicationContext();
        component = new ComponentName(ctx, MediaListener.class);
        listener = l;
    }

    void setPreferredPackage(String pkg) { preferredPackage = pkg == null ? "" : pkg; }

    /** Whether the user granted notification access to PHANTOM. */
    boolean hasAccess() {
        try {
            if (Build.VERSION.SDK_INT >= 27) {
                android.app.NotificationManager nm = ctx.getSystemService(android.app.NotificationManager.class);
                return nm != null && nm.isNotificationListenerAccessGranted(component);
            }
            String s = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
            return s != null && s.contains(component.flattenToString());
        } catch (Exception e) { return false; }
    }

    boolean available() { return controller != null; }

    long position() { return MediaMath.position(statePos, stateAt, stateSpeed, duration, SystemClock.elapsedRealtime()); }

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsChanged = list -> choose(list);

    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata m) { readMetadata(m); notifyChanged(); }
        @Override public void onPlaybackStateChanged(PlaybackState s) { readState(s); notifyChanged(); }
        @Override public void onSessionDestroyed() { choose(currentSessions()); }
    };

    void start() {
        if (started || !hasAccess()) return;
        try {
            msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return;
            msm.addOnActiveSessionsChangedListener(sessionsChanged, component, handler);
            started = true;
            choose(currentSessions());
        } catch (SecurityException e) {
            started = false; // access revoked meanwhile
        }
    }

    void stop() {
        if (msm != null && started) {
            try { msm.removeOnActiveSessionsChangedListener(sessionsChanged); } catch (Exception ignored) { }
        }
        detach();
        started = false;
    }

    private List<MediaController> currentSessions() {
        try { return msm == null ? new ArrayList<>() : msm.getActiveSessions(component); }
        catch (SecurityException e) { return new ArrayList<>(); }
    }

    private void choose(List<MediaController> list) {
        if (list == null) list = new ArrayList<>();
        List<String> pkgs = new ArrayList<>();
        List<Boolean> play = new ArrayList<>();
        for (MediaController mc : list) {
            pkgs.add(mc.getPackageName());
            PlaybackState s = mc.getPlaybackState();
            play.add(s != null && s.getState() == PlaybackState.STATE_PLAYING);
        }
        int i = MediaMath.pick(pkgs, play, preferredPackage);
        MediaController next = i < 0 ? null : list.get(i);
        if (next != null && controller != null && next.getSessionToken().equals(controller.getSessionToken())) return;
        detach();
        controller = next;
        if (controller != null) {
            controller.registerCallback(callback, handler);
            appName = label(controller.getPackageName());
            readMetadata(controller.getMetadata());
            readState(controller.getPlaybackState());
        }
        notifyChanged();
    }

    private void detach() {
        if (controller != null) {
            try { controller.unregisterCallback(callback); } catch (Exception ignored) { }
        }
        controller = null;
        title = ""; artist = ""; appName = ""; duration = 0; playing = false;
        if (art != null) { art = null; }
    }

    private String label(String pkg) {
        try {
            PackageManager pm = ctx.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) { return pkg; }
    }

    private void readMetadata(MediaMetadata m) {
        if (m == null) { title = ""; artist = ""; duration = 0; art = null; return; }
        title = first(m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE), m.getString(MediaMetadata.METADATA_KEY_TITLE));
        artist = first(m.getString(MediaMetadata.METADATA_KEY_ARTIST), m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
                m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE));
        duration = Math.max(0, m.getLong(MediaMetadata.METADATA_KEY_DURATION));
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        art = b == null ? null : downscale(b, 192);
    }

    private void readState(PlaybackState s) {
        if (s == null) { playing = false; statePos = 0; stateAt = 0; stateSpeed = 0; return; }
        playing = s.getState() == PlaybackState.STATE_PLAYING;
        statePos = s.getPosition();
        stateAt = s.getLastPositionUpdateTime();
        stateSpeed = playing ? s.getPlaybackSpeed() : 0;
    }

    private static String first(String... v) {
        for (String s : v) if (s != null && !s.trim().isEmpty()) return s.trim();
        return "";
    }

    /** Keep only a small copy of the cover (RAM on 2GB head units). */
    private static Bitmap downscale(Bitmap b, int max) {
        int w = b.getWidth(), h = b.getHeight();
        if (w <= 0 || h <= 0) return null;
        float s = Math.min(1f, (float) max / Math.max(w, h));
        try { return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)), true); }
        catch (Exception e) { return null; }
    }

    private void notifyChanged() { if (listener != null) listener.onMediaChanged(); }

    // ---- controls (false = no session; caller falls back to media keys)
    boolean playPause() {
        if (controller == null) return false;
        MediaController.TransportControls t = controller.getTransportControls();
        if (playing) t.pause(); else t.play();
        return true;
    }

    boolean next() {
        if (controller == null) return false;
        controller.getTransportControls().skipToNext();
        return true;
    }

    boolean previous() {
        if (controller == null) return false;
        controller.getTransportControls().skipToPrevious();
        return true;
    }
}
