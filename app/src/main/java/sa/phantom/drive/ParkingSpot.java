package sa.phantom.drive;

import java.util.LinkedHashMap;
import java.util.Map;

/** Saved parking location (local only): position, time, optional note, accuracy, auto flag. */
public final class ParkingSpot {
    public final double lat, lng;
    public final long time;
    public final String note;
    public final float accuracy;
    public final boolean auto;

    public ParkingSpot(double lat, double lng, long time, String note, float accuracy, boolean auto) {
        this.lat = lat; this.lng = lng; this.time = time;
        this.note = note == null ? "" : note.length() > 80 ? note.substring(0, 80) : note;
        this.accuracy = accuracy; this.auto = auto;
    }

    public String query() { return NavQuery.format(lat, lng); }

    public ParkingSpot withNote(String n) { return new ParkingSpot(lat, lng, time, n, accuracy, auto); }

    public String toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lat", lat); m.put("lng", lng); m.put("t", time); m.put("note", note);
        m.put("acc", (double) accuracy); m.put("auto", auto);
        return MiniJson.write(m);
    }

    /**
     * Parses the stored JSON. Also accepts the pre-0.9.5 plain "lat,lng" string so an older
     * saved spot is not lost. Returns null for empty or invalid data.
     */
    @SuppressWarnings("unchecked")
    public static ParkingSpot parse(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        double[] legacy = NavQuery.coords(s);
        if (legacy != null) return new ParkingSpot(legacy[0], legacy[1], 0, "", 0, false);
        try {
            Object o = MiniJson.parse(s);
            if (!(o instanceof Map)) return null;
            Map<String, Object> m = (Map<String, Object>) o;
            if (!(m.get("lat") instanceof Number) || !(m.get("lng") instanceof Number)) return null;
            double lat = ((Number) m.get("lat")).doubleValue(), lng = ((Number) m.get("lng")).doubleValue();
            if (NavQuery.coords(NavQuery.format(lat, lng)) == null) return null;
            long t = m.get("t") instanceof Number ? ((Number) m.get("t")).longValue() : 0;
            String note = m.get("note") instanceof String ? (String) m.get("note") : "";
            float acc = m.get("acc") instanceof Number ? ((Number) m.get("acc")).floatValue() : 0;
            boolean auto = Boolean.TRUE.equals(m.get("auto"));
            return new ParkingSpot(lat, lng, t, note, acc, auto);
        } catch (IllegalArgumentException e) { return null; }
    }

    /** "منذ 5 دقائق" style age; empty when the time is unknown. */
    public static String ago(long then, long now) {
        if (then <= 0) return "";
        long m = Math.max(0, (now - then) / 60_000);
        if (m < 1) return "الآن";
        if (m < 60) return "منذ " + m + " دقيقة";
        long h = m / 60;
        if (h < 24) return "منذ " + h + " ساعة";
        return "منذ " + (h / 24) + " يوم";
    }
}
