package sa.phantom.drive;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Local favourite destinations stored as a small JSON array (no cloud, no account). */
public final class Favorites {
    public static final int MAX = 12;

    public static final class Item {
        public final String name, query;
        public Item(String name, String query) { this.name = name; this.query = query; }
    }

    private Favorites() {}

    @SuppressWarnings("unchecked")
    public static List<Item> parse(String json) {
        List<Item> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            Object o = MiniJson.parse(json);
            if (!(o instanceof List)) return out;
            for (Object e : (List<Object>) o) {
                if (!(e instanceof Map) || out.size() >= MAX) continue;
                Object n = ((Map<String, Object>) e).get("n"), q = ((Map<String, Object>) e).get("q");
                if (n instanceof String && q instanceof String && !((String) q).trim().isEmpty())
                    out.add(new Item(clip((String) n, 30), clip((String) q, 200)));
            }
        } catch (IllegalArgumentException ignored) {
            // Corrupt storage: start fresh rather than crash the launcher.
        }
        return out;
    }

    public static String write(List<Item> items) {
        List<Object> a = new ArrayList<>();
        for (int k = 0; k < items.size() && k < MAX; k++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("n", items.get(k).name);
            m.put("q", items.get(k).query);
            a.add(m);
        }
        return MiniJson.write(a);
    }

    private static String clip(String s, int n) { s = s.trim(); return s.length() > n ? s.substring(0, n) : s; }
}
