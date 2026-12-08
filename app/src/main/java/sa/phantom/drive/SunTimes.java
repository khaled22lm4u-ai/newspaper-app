package sa.phantom.drive;

/**
 * Offline sunrise/sunset (NOAA simplified solar position algorithm) so the
 * automatic day/night switch follows the real sky without any network service.
 * Falls back to fixed hours when no location has ever been recorded.
 */
public final class SunTimes {
    public static final int AUTO = 0, DAY = 1, NIGHT = 2;
    public static final double FALLBACK_SUNRISE = 6.0, FALLBACK_SUNSET = 18.0;

    private SunTimes() {}

    /**
     * @return {sunrise, sunset} in local decimal hours, or null for polar day/night.
     * @param tzHours offset of local time from UTC in hours (e.g. +3 for Riyadh).
     */
    public static double[] compute(int dayOfYear, double lat, double lng, double tzHours) {
        double gamma = 2 * Math.PI / 365.0 * (dayOfYear - 1);
        double eqTime = 229.18 * (0.000075 + 0.001868 * Math.cos(gamma) - 0.032077 * Math.sin(gamma)
                - 0.014615 * Math.cos(2 * gamma) - 0.040849 * Math.sin(2 * gamma));
        double decl = 0.006918 - 0.399912 * Math.cos(gamma) + 0.070257 * Math.sin(gamma)
                - 0.006758 * Math.cos(2 * gamma) + 0.000907 * Math.sin(2 * gamma)
                - 0.002697 * Math.cos(3 * gamma) + 0.00148 * Math.sin(3 * gamma);
        double latR = Math.toRadians(lat);
        double cosHa = Math.cos(Math.toRadians(90.833)) / (Math.cos(latR) * Math.cos(decl)) - Math.tan(latR) * Math.tan(decl);
        if (cosHa > 1 || cosHa < -1) return null;
        double ha = Math.toDegrees(Math.acos(cosHa));
        double noonMin = 720 - 4 * lng - eqTime + tzHours * 60;
        double rise = (noonMin - 4 * ha) / 60.0, set = (noonMin + 4 * ha) / 60.0;
        return new double[]{norm(rise), norm(set)};
    }

    private static double norm(double h) { h %= 24; return h < 0 ? h + 24 : h; }

    /** Decides day/night for the given mode and local time (decimal hours). */
    public static boolean isDay(int mode, double hour, double[] riseSet) {
        if (mode == DAY) return true;
        if (mode == NIGHT) return false;
        double rise = riseSet != null ? riseSet[0] : FALLBACK_SUNRISE;
        double set = riseSet != null ? riseSet[1] : FALLBACK_SUNSET;
        return rise < set ? hour >= rise && hour < set : hour >= rise || hour < set;
    }
}
