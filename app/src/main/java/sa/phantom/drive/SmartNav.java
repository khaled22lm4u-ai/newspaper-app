package sa.phantom.drive;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Offline "smart" navigation helpers, pure Java:
 *  - learns which destinations you drive to at which time of day / weekday (stored locally only)
 *  - suggests the most likely destination now
 *  - understands short Arabic voice commands ("خذني البيت", "ودني الدوام", "وين سيارتي", "أقرب بنزين")
 */
public final class SmartNav {
    public static final int MAX_HISTORY = 20;
    /** 4 time slots (night, morning, afternoon, evening) × weekday/weekend. */
    public static final int BUCKETS = 8;

    private SmartNav() {}

    public static final class Entry {
        public String name, query;
        public int count;
        public long last;
        public int[] slots = new int[BUCKETS];
    }

    /** Saudi weekend = Friday & Saturday (Calendar.FRIDAY=6, SATURDAY=7). */
    public static boolean weekend(int calendarDayOfWeek) { return calendarDayOfWeek == 6 || calendarDayOfWeek == 7; }

    public static int bucket(int hour, int calendarDayOfWeek) {
        int slot = hour < 5 ? 0 : hour < 12 ? 1 : hour < 17 ? 2 : 3;
        return slot + (weekend(calendarDayOfWeek) ? 4 : 0);
    }

    // ------------------------------------------------------------------ history
    @SuppressWarnings("unchecked")
    public static List<Entry> parse(String json) {
        List<Entry> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            Object o = MiniJson.parse(json);
            if (!(o instanceof List)) return out;
            for (Object x : (List<Object>) o) {
                if (!(x instanceof Map) || out.size() >= MAX_HISTORY) continue;
                Map<String, Object> m = (Map<String, Object>) x;
                if (!(m.get("q") instanceof String) || !(m.get("n") instanceof String)) continue;
                Entry e = new Entry();
                e.name = clip((String) m.get("n"), 30);
                e.query = clip((String) m.get("q"), 200);
                e.count = m.get("c") instanceof Number ? Math.max(0, ((Number) m.get("c")).intValue()) : 1;
                e.last = m.get("t") instanceof Number ? ((Number) m.get("t")).longValue() : 0;
                if (m.get("s") instanceof List) {
                    List<Object> s = (List<Object>) m.get("s");
                    for (int k = 0; k < BUCKETS && k < s.size(); k++)
                        if (s.get(k) instanceof Number) e.slots[k] = Math.max(0, ((Number) s.get(k)).intValue());
                }
                if (!e.query.isEmpty()) out.add(e);
            }
        } catch (IllegalArgumentException ignored) {
            // corrupt local history: start over
        }
        return out;
    }

    public static String write(List<Entry> list) {
        List<Object> a = new ArrayList<>();
        for (int k = 0; k < list.size() && k < MAX_HISTORY; k++) {
            Entry e = list.get(k);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("n", e.name);
            m.put("q", e.query);
            m.put("c", e.count);
            m.put("t", e.last);
            List<Object> s = new ArrayList<>();
            for (int v : e.slots) s.add(v);
            m.put("s", s);
            a.add(m);
        }
        return MiniJson.write(a);
    }

    /** Records a trip; most recent first; same query merges. */
    public static void record(List<Entry> list, String name, String query, long now, int hour, int dow) {
        if (query == null || query.trim().isEmpty()) return;
        String q = clip(query, 200);
        Entry e = null;
        for (Entry x : list) if (normalize(x.query).equals(normalize(q))) { e = x; break; }
        if (e == null) {
            e = new Entry();
            e.query = q;
            e.name = clip(name == null || name.trim().isEmpty() ? q : name, 30);
        } else {
            list.remove(e);
            if (name != null && !name.trim().isEmpty()) e.name = clip(name, 30);
        }
        e.count++;
        e.last = now;
        e.slots[bucket(hour, dow)]++;
        list.add(0, e);
        while (list.size() > MAX_HISTORY) list.remove(list.size() - 1);
    }

    /**
     * Most likely destination right now, or null. Needs at least two trips in the
     * same time slot so a single random trip is never pushed as a suggestion.
     */
    public static final String REASON_LEARNED = "وجهة تزورها عادةً في هذا الوقت";

    public static Entry suggest(List<Entry> list, long now, int hour, int dow) {
        int b = bucket(hour, dow);
        Entry best = null;
        double bestScore = 0;
        for (Entry e : list) {
            if (e.slots[b] < 2) continue;
            double days = Math.max(0, (now - e.last) / 86_400_000.0);
            double score = e.slots[b] * 3 + e.count * 0.5 - Math.min(days, 30) * 0.2;
            if (score > bestScore) { bestScore = score; best = e; }
        }
        return best;
    }

    // ------------------------------------------------------------------ voice
    public enum Kind {
        HOME, WORK, PARKING, FUEL, PLACE, FAVORITE,
        OPEN_MAPS, OPEN_APPS, PLAY, PAUSE, NEXT, PREVIOUS, VOLUME_UP, VOLUME_DOWN, NIGHT_MODE, DAY_MODE
    }

    /** Saudi / Gulf phrasings for launcher commands (normalised form is matched). Order matters. */
    private static final Object[][] COMMANDS = {
            {Kind.VOLUME_UP, new String[]{"ارفع الصوت", "علي الصوت", "زيد الصوت", "ارفع صوت"}},
            {Kind.VOLUME_DOWN, new String[]{"نزل الصوت", "وطي الصوت", "خفض الصوت", "قلل الصوت", "نزل صوت"}},
            {Kind.PAUSE, new String[]{"وقف الصوت", "وقف الاغنيه", "وقف الموسيقي", "وقف التشغيل", "طفي الصوت", "اسكت", "ايقاف مؤقت"}},
            {Kind.NEXT, new String[]{"اللي بعدها", "الي بعدها", "الاغنيه التاليه", "التاليه", "التالي", "بعدها"}},
            {Kind.PREVIOUS, new String[]{"اللي قبلها", "الي قبلها", "الاغنيه السابقه", "السابقه", "السابق", "قبلها"}},
            {Kind.PLAY, new String[]{"شغل الصوت", "شغل الاغنيه", "شغل الموسيقي", "شغل الاغاني", "كمل الاغنيه", "تشغيل"}},
            {Kind.OPEN_MAPS, new String[]{"افتح الخرائط", "افتح الخريطه", "افتح الملاحه", "افتح قوقل ماب", "افتح جوجل ماب"}},
            {Kind.OPEN_APPS, new String[]{"افتح التطبيقات", "التطبيقات"}},
            {Kind.NIGHT_MODE, new String[]{"الوضع الليلي", "فعل الليلي", "الليلي"}},
            {Kind.DAY_MODE, new String[]{"الوضع النهاري", "فعل النهاري", "النهاري"}},
    };

    public static final class Command {
        public final Kind kind;
        public final String text;     // destination text for PLACE, favourite name for FAVORITE
        Command(Kind k, String t) { kind = k; text = t; }
    }

    /** Arabic normalisation: drop diacritics/tatweel, unify alef/ya/ta-marbuta, collapse spaces. */
    public static String normalize(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if ((c >= 'ً' && c <= 'ْ') || c == 'ـ' || c == 'ٰ') continue;
            if (c == 'أ' || c == 'إ' || c == 'آ') c = 'ا';
            else if (c == 'ى') c = 'ي';
            else if (c == 'ة') c = 'ه';
            else if (c == 'ؤ') c = 'و';
            else if (c == 'ئ') c = 'ي';
            b.append(Character.toLowerCase(c));
        }
        return b.toString().replaceAll("[\\p{Punct}،؟]", " ").replaceAll("\\s+", " ").trim();
    }

    private static final String[] PREFIXES = {
            "ابي اروح الى", "ابي اروح ل", "ابي اروح", "ابغى اروح", "ابغي اروح", "ودني الى", "ودني على", "ودني",
            "وديني", "خذني الى", "خذني على", "خذني", "روح الى", "روح على", "روح", "انتقل الى", "انتقل", "اذهب الى",
            "نافيجيت الى", "ملاحه الى", "الى", "على"};

    private static boolean has(String n, String... words) {
        String padded = " " + n + " ";
        for (String w : words) if (padded.contains(" " + w + " ")) return true;
        return false;
    }

    /** Parses a recognised sentence. favNames: user's favourite names (any form). */
    public static Command parseVoice(String said, List<String> favNames) {
        String n = normalize(said);
        if (n.isEmpty()) return new Command(Kind.PLACE, "");
        if (has(n, "البيت", "بيتي", "المنزل", "منزلي")) return new Command(Kind.HOME, "");
        if (has(n, "الدوام", "دوامي", "العمل", "عملي", "الشغل", "شغلي", "المكتب", "مكتبي")) return new Command(Kind.WORK, "");
        if (has(n, "سيارتي", "موقفي", "الموقف") || n.contains("وين وقفت")) return new Command(Kind.PARKING, "");
        for (Object[] c : COMMANDS)
            for (String phrase : (String[]) c[1])
                if ((" " + n + " ").contains(" " + normalize(phrase) + " ")) return new Command((Kind) c[0], "");
        if (has(n, "بنزين", "وقود", "البنزين", "الوقود")) return new Command(Kind.FUEL, "");
        if (favNames != null) {
            for (String f : favNames) {
                String nf = normalize(f);
                if (!nf.isEmpty() && (" " + n + " ").contains(" " + nf + " ")) return new Command(Kind.FAVORITE, f);
            }
        }
        String rest = n;
        boolean stripped = true;
        while (stripped) {
            stripped = false;
            for (String raw : PREFIXES) {
                String p = normalize(raw);
                if (rest.startsWith(p + " ")) { rest = rest.substring(p.length()).trim(); stripped = true; break; }
            }
        }
        // Keep the user's original wording when nothing was stripped (better for Maps search).
        return new Command(Kind.PLACE, rest.equals(n) ? said.trim() : rest);
    }

    private static String clip(String s, int n) { s = s.trim(); return s.length() > n ? s.substring(0, n) : s; }
}
