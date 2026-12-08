package sa.phantom.drive;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A complete, serialisable theme: layout + colours + card order/visibility +
 * performance mode. Pure Java so it can be unit-tested on the JVM.
 */
public final class ThemeSpec {

    public enum Layout {
        PRO("احترافي"), SPLIT("مقسوم"), MAP_FIRST("الخريطة أولاً"), DASH("لوحة عدادات"), GRID("شبكة"), MINIMAL("بسيط");
        public final String ar;
        Layout(String ar) { this.ar = ar; }
    }

    /** Card identifiers. The dock (apps/phone/themes/settings) is always shown for safety. */
    public static final String MAP = "map", NAV = "nav", SPEED = "speed", MEDIA = "media", FAVS = "favs", CLOCK = "clock";
    public static final List<String> CARDS = Arrays.asList(MAP, NAV, SPEED, MEDIA, FAVS, CLOCK);
    public static final int FORMAT_VERSION = 1;

    public static String cardName(String id) {
        switch (id) {
            case MAP: return "الخريطة الحية";
            case NAV: return "الملاحة";
            case SPEED: return "العدادات والرحلة";
            case MEDIA: return "الوسائط";
            case FAVS: return "المفضلة";
            case CLOCK: return "الساعة";
            default: return id;
        }
    }

    public String name = "PHANTOM";
    public Layout layout = Layout.PRO;
    public int bg1 = 0xFF08111F, bg2 = 0xFF0F2740, accent = 0xFF62D7FF;
    /** Gradient angle, multiple of 45. */
    public int angle = 135;
    /** Corner radius in dp, 0..32. */
    public int radius = 18;
    /** 0 = small, 1 = medium, 2 = large. */
    public int size = 1;
    public List<String> order = new ArrayList<>(CARDS);
    public Set<String> hidden = new LinkedHashSet<>();
    /** Economy mode: flat colours, slower GPS polling, no outlines. */
    public boolean economy = false;
    /** Digital cluster look: 0 luxury, 1 sport, 2 minimal HUD. */
    public int cluster = 0;
    /** Live-map share in the PRO layout: 0 = 60%, 1 = 65%, 2 = 70%. */
    public int mapSize = 1;
    /** Bottom dock items in order; "settings" can never be removed (safety: always reachable). */
    public List<String> dock = new ArrayList<>(DOCK_DEFAULT);
    public Set<String> dockHidden = new LinkedHashSet<>();

    public static final String D_APPS = "apps", D_PHONE = "phone", D_NAV = "nav", D_HUB = "hub",
            D_THEMES = "themes", D_SETTINGS = "settings", D_MUSIC = "music", D_VOICE = "voice";
    public static final List<String> DOCK_ALL = Arrays.asList(D_APPS, D_PHONE, D_NAV, D_HUB, D_THEMES, D_SETTINGS, D_MUSIC, D_VOICE);
    public static final List<String> DOCK_DEFAULT = Arrays.asList(D_APPS, D_PHONE, D_NAV, D_THEMES, D_SETTINGS, D_HUB, D_MUSIC, D_VOICE);
    public static final int DOCK_MAX = 6;

    public static String dockName(String id) {
        switch (id) {
            case D_APPS: return "التطبيقات";
            case D_PHONE: return "الهاتف";
            case D_NAV: return "الملاحة";
            case D_HUB: return "الوجهات";
            case D_THEMES: return "الثيمات";
            case D_SETTINGS: return "الإعدادات";
            case D_MUSIC: return "المشغّل";
            case D_VOICE: return "أمر صوتي";
            default: return id;
        }
    }

    /** Visible dock items, at most DOCK_MAX, settings always included. */
    public List<String> visibleDock() {
        List<String> out = new ArrayList<>();
        for (String d : dock) if (!dockHidden.contains(d) || D_SETTINGS.equals(d)) out.add(d);
        while (out.size() > DOCK_MAX) {
            int drop = out.size() - 1;
            if (D_SETTINGS.equals(out.get(drop))) drop--;
            out.remove(drop);
        }
        return out;
    }

    /** Map weight against the side column for the PRO layout. */
    public float mapWeight() { return mapSize == 0 ? 1.5f : mapSize == 2 ? 2.33f : 1.85f; }

    public ThemeSpec copy() {
        ThemeSpec t = new ThemeSpec();
        t.name = name; t.layout = layout; t.bg1 = bg1; t.bg2 = bg2; t.accent = accent;
        t.angle = angle; t.radius = radius; t.size = size;
        t.order = new ArrayList<>(order); t.hidden = new LinkedHashSet<>(hidden); t.economy = economy;
        t.cluster = cluster; t.mapSize = mapSize;
        t.dock = new ArrayList<>(dock); t.dockHidden = new LinkedHashSet<>(dockHidden);
        return t;
    }

    public List<String> visibleCards() {
        List<String> out = new ArrayList<>();
        for (String c : order) if (!hidden.contains(c)) out.add(c);
        return out;
    }

    public float sizeScale() { return size == 0 ? 0.86f : size == 2 ? 1.18f : 1f; }

    // ------------------------------------------------------------------ presets
    private static ThemeSpec p(String name, Layout l, int bg1, int bg2, int accent, int angle, int radius, String... order) {
        ThemeSpec t = new ThemeSpec();
        t.name = name; t.layout = l; t.bg1 = bg1; t.bg2 = bg2; t.accent = accent; t.angle = angle; t.radius = radius;
        if (order.length > 0) {
            t.order = new ArrayList<>(Arrays.asList(order));
            for (String c : CARDS) if (!t.order.contains(c)) { t.order.add(c); t.hidden.add(c); }
        }
        return t;
    }

    private static ThemeSpec lux(String name, Layout l, int bg1, int bg2, int accent, int angle, int radius, int cluster, int mapSize, String... order) {
        ThemeSpec t = p(name, l, bg1, bg2, accent, angle, radius, order);
        t.cluster = cluster;
        t.mapSize = mapSize;
        return t;
    }

    /**
     * 12 luxury cockpit profiles (v0.9). Inspired by the restraint of premium factory systems,
     * using only original colour values — no brand names, logos or artwork.
     */
    public static List<ThemeSpec> luxury() {
        List<ThemeSpec> l = new ArrayList<>();
        l.add(lux("Phantom Midnight", Layout.PRO,       0xFF05080F, 0xFF0C1626, 0xFF6FC8FF, 135, 22, 0, 1, MAP, CLOCK, MEDIA, FAVS));
        l.add(lux("Executive Black",  Layout.PRO,       0xFF07070A, 0xFF141418, 0xFFD9D9DE, 180, 14, 0, 1, MAP, CLOCK, MEDIA));
        l.add(lux("Titanium",         Layout.PRO,       0xFF14171B, 0xFF262B31, 0xFFB9C3CE, 90, 16, 2, 1, MAP, SPEED, MEDIA));
        l.add(lux("Arctic",           Layout.PRO,       0xFF06131E, 0xFF0E2A3F, 0xFF8FE3FF, 135, 24, 0, 2, MAP, CLOCK, FAVS));
        l.add(lux("Sport GT",         Layout.DASH,      0xFF0B0B0D, 0xFF1C1416, 0xFFFF4D3D, 45, 8, 1, 1, SPEED, MAP, MEDIA, CLOCK));
        l.add(lux("Crimson",          Layout.PRO,       0xFF12070A, 0xFF2A0F15, 0xFFE0485C, 135, 18, 1, 1, MAP, SPEED, MEDIA));
        l.add(lux("Emerald",          Layout.PRO,       0xFF041410, 0xFF0B2A21, 0xFF4FD6A0, 135, 20, 0, 1, MAP, CLOCK, MEDIA, FAVS));
        l.add(lux("Royal Gold",       Layout.PRO,       0xFF0B0906, 0xFF1D1811, 0xFFD8B46A, 180, 18, 0, 1, MAP, CLOCK, MEDIA));
        l.add(lux("Desert Luxury",    Layout.PRO,       0xFF1A130C, 0xFF35271A, 0xFFE6C08A, 45, 24, 0, 1, MAP, CLOCK, FAVS));
        l.add(lux("Pure OLED",        Layout.PRO,       0xFF000000, 0xFF000000, 0xFF9AD8FF, 0, 16, 2, 2, MAP, CLOCK, MEDIA));
        l.add(lux("Classic Cockpit",  Layout.DASH,      0xFF0D0F12, 0xFF1B1F24, 0xFFF2F2F2, 90, 12, 1, 1, SPEED, NAV, MEDIA, CLOCK));
        l.add(lux("Nordic Minimal",   Layout.MINIMAL,   0xFFEEF1F4, 0xFFDDE3EA, 0xFF2F5D8A, 135, 28, 2, 1, CLOCK, MAP, MEDIA));
        return l;
    }

    /** All presets: 12 luxury profiles first, then the 15 classic themes. */
    public static List<ThemeSpec> presets() {
        List<ThemeSpec> l = luxury();
        l.addAll(classic());
        return l;
    }

    /** 15 original classic presets spanning every layout. No third-party artwork. */
    public static List<ThemeSpec> classic() {
        List<ThemeSpec> l = new ArrayList<>();
        l.add(p("PHANTOM",       Layout.PRO,       0xFF060B16, 0xFF0E1E33, 0xFF62D7FF, 135, 20, MAP, CLOCK, MEDIA, FAVS));
        l.add(p("MAP FIRST",     Layout.MAP_FIRST, 0xFF07131C, 0xFF0B2A36, 0xFF52F2D0, 90, 16, MAP, NAV, FAVS, MEDIA));
        l.add(p("DESERT",        Layout.DASH,      0xFF221A10, 0xFF4A3520, 0xFFE8BD64, 45, 22, SPEED, MAP, MEDIA, CLOCK));
        l.add(p("HORIZON",       Layout.PRO,       0xFF081626, 0xFF173A5E, 0xFF79B9FF, 180, 20, MAP, CLOCK, FAVS, MEDIA));
        l.add(p("BLACK DIAMOND", Layout.GRID,      0xFF0B0A08, 0xFF1F1A12, 0xFFE8BD64, 135, 10, MAP, NAV, SPEED, MEDIA, FAVS, CLOCK));
        l.add(p("NEURAL",        Layout.MAP_FIRST, 0xFF051416, 0xFF0D3036, 0xFF4FF0C8, 135, 24, MAP, SPEED, MEDIA));
        l.add(p("INFINITY",      Layout.MINIMAL,   0xFF0C0D12, 0xFF1B1D28, 0xFFB8CCFF, 90, 28, CLOCK, NAV));
        l.add(p("AURORA",        Layout.GRID,      0xFF140F24, 0xFF2D1F4D, 0xFFC5A0FF, 45, 20, NAV, MEDIA, SPEED, FAVS));
        l.add(p("COMMANDER",     Layout.DASH,      0xFF12160F, 0xFF2A3322, 0xFFB5CE76, 90, 6, SPEED, NAV, FAVS, CLOCK));
        l.add(p("ICE",           Layout.PRO,       0xFF0D1B29, 0xFF1F3D58, 0xFFA9E5FF, 135, 18, MAP, CLOCK, MEDIA));
        l.add(p("FOREST",        Layout.SPLIT,     0xFF0A1C15, 0xFF173B2C, 0xFF75DC9B, 90, 16, MAP, MEDIA, SPEED));
        l.add(p("SUNSET",        Layout.DASH,      0xFF24121A, 0xFF4E2430, 0xFFFFA681, 45, 24, MEDIA, NAV, SPEED, CLOCK));
        l.add(p("GRAPHITE",      Layout.MINIMAL,   0xFF16181D, 0xFF2A2E36, 0xFFC6D1DD, 180, 12, NAV, MEDIA));
        l.add(p("OCEAN",         Layout.GRID,      0xFF061E2B, 0xFF0C3D52, 0xFF6CE6D9, 135, 18, NAV, SPEED, FAVS, MEDIA, CLOCK));
        l.add(p("DAYLIGHT",      Layout.PRO,       0xFFE8EDF3, 0xFFCAD7E6, 0xFF075DAF, 135, 18, MAP, CLOCK, MEDIA, FAVS));
        return l;
    }

    public static ThemeSpec defaults() { return luxury().get(0); }

    // ------------------------------------------------------------------ palette
    /** Concrete colours for drawing, derived for day or night. */
    public static final class Palette {
        public int bg1, bg2, panel, stroke, accent, fg, muted, onAccent;
    }

    public Palette palette(boolean day) {
        Palette p = new Palette();
        if (day && Colors.luminance(bg1) < 0.5) {
            // Derive a bright, glare-friendly day version of a dark theme.
            p.bg1 = Colors.mix(accent, 0xFFFFFFFF, 0.90f);
            p.bg2 = Colors.mix(accent, 0xFFFFFFFF, 0.78f);
            p.panel = 0xF2FFFFFF;
            p.accent = Colors.ensureContrast(accent, 0xFFFFFFFF, 3.0);
        } else if (!day && Colors.luminance(bg1) >= 0.5) {
            // Derive a dark night version of a light theme (reduces glare at night).
            p.bg1 = Colors.mix(accent, 0xFF000000, 0.88f);
            p.bg2 = Colors.mix(accent, 0xFF000000, 0.75f);
            p.panel = Colors.withAlpha(Colors.mix(p.bg1, 0xFFFFFFFF, 0.08f), 0xE6);
            p.accent = Colors.ensureContrast(Colors.mix(accent, 0xFFFFFFFF, 0.45f), p.panel, 3.0);
        } else {
            p.bg1 = bg1; p.bg2 = bg2;
            boolean light = Colors.luminance(bg1) >= 0.5;
            p.panel = light ? 0xF2FFFFFF : Colors.withAlpha(Colors.mix(bg1, 0xFFFFFFFF, 0.08f), 0xE6);
            p.accent = Colors.ensureContrast(accent, Colors.opaque(p.panel), 3.0);
        }
        int solidPanel = Colors.opaque(p.panel);
        boolean lightPanel = Colors.luminance(solidPanel) >= 0.5;
        p.fg = lightPanel ? 0xFF142035 : 0xFFFFFFFF;
        p.muted = lightPanel ? 0xFF46566C : 0xFFA9BBCF;
        p.stroke = Colors.withAlpha(p.accent, 0x55);
        // Pick whichever text colour reads better on the accent; nudge the accent if neither reaches 3:1.
        p.onAccent = Colors.contrast(0xFF0A1220, p.accent) >= Colors.contrast(0xFFFFFFFF, p.accent) ? 0xFF0A1220 : 0xFFFFFFFF;
        if (Colors.contrast(p.onAccent, p.accent) < 3.0)
            p.accent = Colors.ensureContrast(p.accent, p.onAccent, 3.0);
        if (economy) { p.bg2 = p.bg1; }
        return p;
    }

    // ------------------------------------------------------------------ JSON
    public String toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("app", "PHANTOM_DRIVE");
        m.put("version", FORMAT_VERSION);
        m.put("name", name);
        m.put("layout", layout.name());
        m.put("bg1", Colors.hex(bg1));
        m.put("bg2", Colors.hex(bg2));
        m.put("accent", Colors.hex(accent));
        m.put("angle", angle);
        m.put("radius", radius);
        m.put("size", size);
        m.put("order", new ArrayList<Object>(order));
        m.put("hidden", new ArrayList<Object>(hidden));
        m.put("economy", economy);
        m.put("cluster", cluster);
        m.put("mapSize", mapSize);
        m.put("dock", new ArrayList<Object>(dock));
        m.put("dockHidden", new ArrayList<Object>(dockHidden));
        return MiniJson.write(m);
    }

    /**
     * Strict, whitelist-based import. Unknown keys are ignored, every value is
     * validated and clamped; anything malformed throws IllegalArgumentException.
     */
    @SuppressWarnings("unchecked")
    public static ThemeSpec fromJson(String json) {
        Object o = MiniJson.parse(json);
        if (!(o instanceof Map)) throw new IllegalArgumentException("not an object");
        Map<String, Object> m = (Map<String, Object>) o;
        ThemeSpec t = defaults();
        Object v;
        if ((v = m.get("name")) != null) {
            String n = String.valueOf(v).replaceAll("[\\p{Cntrl}]", "").trim();
            if (n.isEmpty()) n = "CUSTOM";
            t.name = n.length() > 24 ? n.substring(0, 24) : n;
        }
        if ((v = m.get("layout")) != null) {
            try { t.layout = Layout.valueOf(String.valueOf(v).toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException e) { throw new IllegalArgumentException("bad layout"); }
        }
        if ((v = m.get("bg1")) != null) t.bg1 = Colors.parseHex(String.valueOf(v));
        if ((v = m.get("bg2")) != null) t.bg2 = Colors.parseHex(String.valueOf(v));
        if ((v = m.get("accent")) != null) t.accent = Colors.parseHex(String.valueOf(v));
        if ((v = m.get("angle")) instanceof Number) t.angle = (((int) Math.round(((Number) v).doubleValue()) % 360 + 360) % 360) / 45 * 45;
        if ((v = m.get("radius")) instanceof Number) t.radius = clamp((int) Math.round(((Number) v).doubleValue()), 0, 32);
        if ((v = m.get("size")) instanceof Number) t.size = clamp((int) Math.round(((Number) v).doubleValue()), 0, 2);
        if ((v = m.get("economy")) instanceof Boolean) t.economy = (Boolean) v;
        if ((v = m.get("cluster")) instanceof Number) t.cluster = clamp((int) Math.round(((Number) v).doubleValue()), 0, 2);
        if ((v = m.get("mapSize")) instanceof Number) t.mapSize = clamp((int) Math.round(((Number) v).doubleValue()), 0, 2);
        if ((v = m.get("dock")) instanceof List) {
            List<String> d = new ArrayList<>();
            for (Object c : (List<Object>) v) if (c instanceof String && DOCK_ALL.contains(c) && !d.contains(c)) d.add((String) c);
            for (String c : DOCK_DEFAULT) if (!d.contains(c)) d.add(c);
            t.dock = d;
        }
        if ((v = m.get("dockHidden")) instanceof List) {
            Set<String> hd = new LinkedHashSet<>();
            for (Object c : (List<Object>) v) if (c instanceof String && DOCK_ALL.contains(c) && !D_SETTINGS.equals(c)) hd.add((String) c);
            t.dockHidden = hd;
        }
        if ((v = m.get("order")) instanceof List) {
            List<String> ord = new ArrayList<>();
            for (Object c : (List<Object>) v) if (c instanceof String && CARDS.contains(c) && !ord.contains(c)) ord.add((String) c);
            for (String c : CARDS) if (!ord.contains(c)) ord.add(c);
            t.order = ord;
        }
        if ((v = m.get("hidden")) instanceof List) {
            Set<String> h = new LinkedHashSet<>();
            for (Object c : (List<Object>) v) if (c instanceof String && CARDS.contains(c)) h.add((String) c);
            if (h.size() >= CARDS.size()) h.remove(NAV); // never allow an empty home screen
            t.hidden = h;
        }
        return t;
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    // ------------------------------------------------------------------ colours
    public static final class Colors {
        private Colors() {}

        public static int parseHex(String s) {
            if (s == null) throw new IllegalArgumentException("color");
            s = s.trim();
            if (!s.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("bad color " + s);
            return 0xFF000000 | Integer.parseInt(s.substring(1), 16);
        }

        public static String hex(int c) { return String.format(Locale.ROOT, "#%06X", c & 0xFFFFFF); }

        public static int withAlpha(int c, int a) { return (a << 24) | (c & 0xFFFFFF); }

        public static int opaque(int c) { return 0xFF000000 | (c & 0xFFFFFF); }

        /** Linear mix: t=0 gives a, t=1 gives b. */
        public static int mix(int a, int b, float t) {
            int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t + 0.5f);
            int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t + 0.5f);
            int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t + 0.5f);
            return 0xFF000000 | (r << 16) | (g << 8) | bl;
        }

        private static double ch(int v) {
            double c = v / 255.0;
            return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
        }

        public static double luminance(int c) {
            return 0.2126 * ch((c >> 16) & 255) + 0.7152 * ch((c >> 8) & 255) + 0.0722 * ch(c & 255);
        }

        public static double contrast(int a, int b) {
            double la = luminance(a), lb = luminance(b);
            return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
        }

        /** Darken or lighten fg toward black/white until it reaches the contrast ratio on bg. */
        public static int ensureContrast(int fg, int bg, double ratio) {
            int target = luminance(bg) >= 0.5 ? 0xFF000000 : 0xFFFFFFFF;
            int c = opaque(fg);
            for (int k = 0; k < 20 && contrast(c, bg) < ratio; k++) c = mix(c, target, 0.12f);
            return c;
        }
    }
}
