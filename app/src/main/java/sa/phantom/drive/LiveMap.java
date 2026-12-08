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
    private boolean failed;
    private int lifecycle; // 0 created, 1 started, 2 resumed

    LiveMap(Activity a) { activity = a; }

    boolean failed() { return failed; }

    /** Camera tilt while following (0 = flat 2D; ULTRA uses 2.5D). */
    void setPitch(double p) {
        if (p == pitch) return;
        pitch = p;
        if (map != null) {
            try { map.getLocationComponent().tiltWhileTracking(p); } catch (Throwable ignored) { }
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
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) following = false;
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
            if (following) lc.setCameraMode(CameraMode.TRACKING_GPS);
            lc.tiltWhileTracking(pitch);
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
        } catch (Throwable ignored) { }
    }

    /** Back to "follow me" after the driver panned the map. */
    void recenter() {
        following = true;
        if (map == null) return;
        try {
            LocationComponent lc = map.getLocationComponent();
            if (lc.isLocationComponentActivated()) {
                lc.setCameraMode(CameraMode.TRACKING_GPS);
                map.animateCamera(CameraUpdateFactory.zoomTo(16));
            } else if (lastLocation != null) {
                map.animateCamera(CameraUpdateFactory.newLatLngZoom(
                        new LatLng(lastLocation.getLatitude(), lastLocation.getLongitude()), 16));
            }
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
            ViewGroup p = (ViewGroup) view.getParent();
            if (p != null) p.removeView(view);
            view.onDestroy();
        }
        view = null; map = null; style = null; styleUrl = null;
    }
}
