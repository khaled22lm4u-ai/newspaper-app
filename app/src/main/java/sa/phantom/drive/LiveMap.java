package sa.phantom.drive;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.location.Location;
import android.view.View;
import android.view.ViewGroup;

import org.maplibre.android.MapLibre;
import org.maplibre.android.camera.CameraPosition;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.location.LocationComponent;
import org.maplibre.android.location.LocationComponentActivationOptions;
import org.maplibre.android.location.modes.CameraMode;
import org.maplibre.android.location.modes.RenderMode;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.Style;
import org.maplibre.android.style.expressions.Expression;
import org.maplibre.android.style.layers.Layer;
import org.maplibre.android.style.layers.PropertyFactory;
import org.maplibre.android.style.layers.SymbolLayer;

/**
 * Live vector map inside the launcher: MapLibre Native (BSD) + OpenFreeMap public tiles
 * (OpenStreetMap data, free, no API key, no account). One MapView instance is kept for the
 * whole activity and re-parented on every re-render, so theme changes never reload the map.
 */
final class LiveMap {
    /** Follow modes. HEADING = map turns with the car; NORTH = north always up; OVERVIEW = free 2D view. */
    enum ViewMode { HEADING, NORTH, OVERVIEW }

    interface Listener {
        /** Long-press on the map (destination picking; the activity enforces the driving lock). */
        void onMapLongPress(double lat, double lng);
        /** Style or tiles could not be loaded (usually no internet). */
        void onMapLoadFailed();
    }

    private static final long AUTO_RECENTER_MS = 12_000;

    static final String STYLE_DAY = "https://tiles.openfreemap.org/styles/positron";
    static final String STYLE_NIGHT = "https://tiles.openfreemap.org/styles/dark";

    private final Activity activity;
    private MapView view;
    private MapLibreMap map;
    private Style style;
    private String styleUrl;
    private Location lastLocation;
    private double startLat = 24.7136, startLng = 46.6753, startZoom = 11;
    private boolean following = true;
    private double pitch;
    private ViewMode mode = ViewMode.HEADING;
    private double lastZoom = -1;
    private Listener listener;
    private final Runnable autoRecenter = this::recenter;
    private boolean failed;
    private int lifecycle; // 0 created, 1 started, 2 resumed

    LiveMap(Activity a) { activity = a; }

    boolean failed() { return failed; }

    void setListener(Listener l) { listener = l; }

    ViewMode viewMode() { return mode; }

    /** Applies a follow mode immediately. */
    void setViewMode(ViewMode m) {
        mode = m;
        following = m != ViewMode.OVERVIEW;
        lastZoom = -1;
        if (map == null) return;
        try {
            LocationComponent lc = map.getLocationComponent();
            if (m == ViewMode.OVERVIEW) {
                if (lc.isLocationComponentActivated()) lc.setCameraMode(CameraMode.NONE);
                map.animateCamera(CameraUpdateFactory.newCameraPosition(new CameraPosition.Builder()
                        .target(lastLocation != null ? new LatLng(lastLocation.getLatitude(), lastLocation.getLongitude())
                                : map.getCameraPosition().target)
                        .zoom(12.5).tilt(0).bearing(0).build()), 600);
            } else if (lc.isLocationComponentActivated()) {
                lc.setCameraMode(m == ViewMode.NORTH ? CameraMode.TRACKING_GPS_NORTH : CameraMode.TRACKING_GPS);
                lc.tiltWhileTracking(m == ViewMode.NORTH ? 0 : pitch);
            }
        } catch (Throwable ignored) { }
    }

    /** Camera tilt while following (0 = flat 2D; ULTRA uses 2.5D). */
    void setPitch(double p) {
        if (p == pitch) return;
        pitch = p;
        if (map != null) {
            try { if (mode == ViewMode.HEADING) map.getLocationComponent().tiltWhileTracking(p); } catch (Throwable ignored) { }
        }
    }

    void setStart(double lat, double lng, boolean known) {
        startLat = lat; startLng = lng; startZoom = known ? 14 : 5;
        if (!known) { startLat = 24.0; startLng = 45.0; }
    }

    /** Returns the map view detached from any previous parent, creating it on first use. */
    View obtain(boolean night) {
        if (failed) return null;
        try {
            if (view == null) create();
            ViewGroup p = (ViewGroup) view.getParent();
            if (p != null) p.removeView(view);
            setStyle(night ? STYLE_NIGHT : STYLE_DAY);
            return view;
        } catch (Throwable t) {
            // No OpenGL ES 3 / native library problem: the launcher keeps working without a map.
            failed = true;
            view = null;
            return null;
        }
    }

    private void create() {
        MapLibre.getInstance(activity);
        view = new MapView(activity);
        view.onCreate(null);
        view.addOnDidFailLoadingMapListener(msg -> { if (listener != null) listener.onMapLoadFailed(); });
        if (lifecycle >= 1) view.onStart();
        if (lifecycle >= 2) view.onResume();
        view.getMapAsync(m -> {
            map = m;
            m.getUiSettings().setRotateGesturesEnabled(false);
            m.getUiSettings().setTiltGesturesEnabled(false);
            m.getUiSettings().setCompassEnabled(false);
            m.getUiSettings().setLogoEnabled(false);
            m.getUiSettings().setAttributionEnabled(true); // OpenStreetMap attribution must stay visible
            m.setMinZoomPreference(3);
            m.setMaxZoomPreference(18);
            m.setCameraPosition(new CameraPosition.Builder()
                    .target(new LatLng(startLat, startLng)).zoom(startZoom).build());
            m.addOnCameraMoveStartedListener(reason -> {
                if (reason != MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) return;
                // Driver panned the map: stop following, then smart-recenter after a quiet period.
                following = false;
                if (view != null) {
                    view.removeCallbacks(autoRecenter);
                    if (mode != ViewMode.OVERVIEW) view.postDelayed(autoRecenter, AUTO_RECENTER_MS);
                }
            });
            m.addOnMapLongClickListener(point -> {
                if (listener != null) listener.onMapLongPress(point.getLatitude(), point.getLongitude());
                return true;
            });
            if (styleUrl != null) loadStyle(styleUrl);
        });
    }

    private void setStyle(String url) {
        if (url.equals(styleUrl)) return;
        styleUrl = url;
        if (map != null) loadStyle(url);
    }

    private void loadStyle(String url) {
        style = null;
        map.setStyle(new Style.Builder().fromUri(url), s -> {
            style = s;
            arabicLabels(s);
            enableLocation(s);
        });
    }

    /** Prefer Arabic names (name:ar) for place/road labels, falling back to the local name. */
    private static void arabicLabels(Style s) {
        for (Layer l : s.getLayers()) {
            if (!(l instanceof SymbolLayer)) continue;
            try {
                SymbolLayer sl = (SymbolLayer) l;
                String current = String.valueOf(sl.getTextField().getExpression()) + sl.getTextField().getValue();
                if (!current.contains("name")) continue; // keep road numbers, house numbers, etc.
                sl.setProperties(PropertyFactory.textField(
                        Expression.coalesce(Expression.get("name:ar"), Expression.get("name"))));
            } catch (Throwable ignored) { }
        }
    }

    private boolean hasLocationPermission() {
        return activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void enableLocation(Style s) {
        if (!hasLocationPermission()) return;
        try {
            LocationComponent lc = map.getLocationComponent();
            // We feed fixes from the launcher's own GPS listener: no second location engine.
            lc.activateLocationComponent(LocationComponentActivationOptions.builder(activity, s)
                    .useDefaultLocationEngine(false).build());
            lc.setLocationComponentEnabled(true);
            lc.setRenderMode(RenderMode.GPS);
            if (following) {
                lc.setCameraMode(mode == ViewMode.NORTH ? CameraMode.TRACKING_GPS_NORTH : CameraMode.TRACKING_GPS);
                lc.tiltWhileTracking(mode == ViewMode.HEADING ? pitch : 0);
            }
            if (lastLocation != null) lc.forceLocationUpdate(lastLocation);
        } catch (Throwable ignored) { }
    }

    void update(Location l) {
        lastLocation = l;
        if (map == null || style == null) return;
        try {
            LocationComponent lc = map.getLocationComponent();
            if (!lc.isLocationComponentActivated()) { enableLocation(style); return; }
            lc.forceLocationUpdate(l);
            // Speed-based zoom while following; only re-zoom when the band changes (no constant animation).
            if (following && mode != ViewMode.OVERVIEW && l.hasSpeed()) {
                double z = NavQuery.zoomForSpeed(l.getSpeed() * 3.6f);
                if (Math.abs(z - lastZoom) > 0.01) { lastZoom = z; lc.zoomWhileTracking(z); }
            }
        } catch (Throwable ignored) { }
    }

    /** Back to "follow me" after the driver panned the map. */
    void recenter() {
        if (view != null) view.removeCallbacks(autoRecenter);
        if (mode == ViewMode.OVERVIEW) mode = ViewMode.HEADING;
        following = true;
        lastZoom = -1;
        if (map == null) return;
        try {
            LocationComponent lc = map.getLocationComponent();
            if (lc.isLocationComponentActivated()) {
                lc.setCameraMode(mode == ViewMode.NORTH ? CameraMode.TRACKING_GPS_NORTH : CameraMode.TRACKING_GPS);
                lc.tiltWhileTracking(mode == ViewMode.HEADING ? pitch : 0);
                lc.zoomWhileTracking(16);
            } else if (lastLocation != null) {
                map.animateCamera(CameraUpdateFactory.newLatLngZoom(
                        new LatLng(lastLocation.getLatitude(), lastLocation.getLongitude()), 16));
            }
        } catch (Throwable ignored) { }
    }

    private org.maplibre.android.annotations.Marker pointMarker;

    /** Shows a saved point (e.g. the parked car) and pauses following until "my location". */
    void showPoint(double lat, double lng) {
        if (map == null) return;
        following = false;
        try {
            LocationComponent lc = map.getLocationComponent();
            if (lc.isLocationComponentActivated()) lc.setCameraMode(CameraMode.NONE);
            if (pointMarker != null) map.removeMarker(pointMarker);
            pointMarker = map.addMarker(new org.maplibre.android.annotations.MarkerOptions()
                    .position(new LatLng(lat, lng)).title("سيارتي"));
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(lat, lng), 17), 800);
        } catch (Throwable ignored) { }
    }

    void zoom(boolean in) {
        if (map != null) map.animateCamera(in ? CameraUpdateFactory.zoomIn() : CameraUpdateFactory.zoomOut());
    }

    // ---- lifecycle forwarding (MapLibre requires it) ----
    void onStart() { lifecycle = 1; if (view != null) view.onStart(); }
    void onResume() { lifecycle = 2; if (view != null) view.onResume(); }
    void onPause() { lifecycle = 1; if (view != null) view.onPause(); }
    void onStop() { lifecycle = 0; if (view != null) view.onStop(); }
    void onLowMemory() { if (view != null) view.onLowMemory(); }

    void onDestroy() {
        if (view != null) {
            view.removeCallbacks(autoRecenter);
            ViewGroup p = (ViewGroup) view.getParent();
            if (p != null) p.removeView(view);
            view.onDestroy();
        }
        view = null; map = null; style = null; styleUrl = null; pointMarker = null;
    }
}
