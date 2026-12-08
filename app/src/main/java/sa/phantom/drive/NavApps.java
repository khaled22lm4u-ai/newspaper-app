package sa.phantom.drive;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

/**
 * Navigation-app manager: detects installed navigation apps (Google Maps, Organic Maps, Waze)
 * and resolves the user's choice. Package visibility is declared in the manifest &lt;queries&gt;.
 */
final class NavApps {
    private final PackageManager pm;
    private final SharedPreferences prefs;

    NavApps(Context c, SharedPreferences prefs) {
        this.pm = c.getPackageManager();
        this.prefs = prefs;
    }

    /** Installed and not disabled. */
    boolean installed(String pkg) {
        try { return pm.getApplicationInfo(pkg, 0).enabled; }
        catch (Exception e) { return false; }
    }

    /** Chosen navigation app; defaults to the first one installed (Google Maps, Organic Maps, Waze). */
    String navPackage() {
        String p = prefs.getString("navApp", "");
        if (!p.isEmpty()) return p;
        for (String c : NavQuery.APP_PACKAGES) if (installed(c)) return c;
        return NavQuery.MAPS_PACKAGE;
    }

    String shortName() {
        String p = navPackage();
        return NavQuery.ORGANIC_PACKAGE.equals(p) ? "Organic Maps" : NavQuery.WAZE_PACKAGE.equals(p) ? "Waze" : "Google Maps";
    }
}
