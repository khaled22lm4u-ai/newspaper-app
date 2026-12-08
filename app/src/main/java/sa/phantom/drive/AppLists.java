package sa.phantom.drive;

import java.util.ArrayList;
import java.util.List;

/** Pure helpers for the app drawer's local lists (favourites, recents, hidden). */
public final class AppLists {
    public static final int MAX_RECENT = 8, MAX_FAV = 24, MAX_HIDDEN = 200;

    private AppLists() {}

    @SuppressWarnings("unchecked")
    public static List<String> parse(String json, int max) {
        List<String> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            Object o = MiniJson.parse(json);
            if (o instanceof List)
                for (Object x : (List<Object>) o)
                    if (x instanceof String && ((String) x).length() <= 300 && !out.contains(x) && out.size() < max) out.add((String) x);
        } catch (IllegalArgumentException ignored) { }
        return out;
    }

    public static String write(List<String> l) { return MiniJson.write(new ArrayList<Object>(l)); }

    /** Most recent first, no duplicates, bounded. */
    public static List<String> touch(List<String> recent, String id) {
        List<String> out = new ArrayList<>(recent);
        out.remove(id);
        out.add(0, id);
        while (out.size() > MAX_RECENT) out.remove(out.size() - 1);
        return out;
    }

    /** Adds when missing, removes when present (bounded). */
    public static List<String> toggle(List<String> list, String id, int max) {
        List<String> out = new ArrayList<>(list);
        if (!out.remove(id) && out.size() < max) out.add(id);
        return out;
    }

    /** Case-insensitive, Arabic-normalised label match for search. */
    public static boolean matches(String label, String query) {
        if (query == null || query.trim().isEmpty()) return true;
        return SmartNav.normalize(label).contains(SmartNav.normalize(query));
    }
}
