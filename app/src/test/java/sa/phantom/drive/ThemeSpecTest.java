package sa.phantom.drive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

public class ThemeSpecTest {

    @Test public void twelveLuxuryPlusFifteenClassicUniquePresetsCoverEveryLayout() {
        assertEquals(12, ThemeSpec.luxury().size());
        assertEquals(15, ThemeSpec.classic().size());
        List<ThemeSpec> ps = ThemeSpec.presets();
        assertEquals(27, ps.size());
        Set<String> names = new HashSet<>();
        EnumSet<ThemeSpec.Layout> layouts = EnumSet.noneOf(ThemeSpec.Layout.class);
        for (ThemeSpec p : ps) { names.add(p.name); layouts.add(p.layout); }
        assertEquals(27, names.size());
        assertTrue(names.containsAll(java.util.Arrays.asList("Phantom Midnight", "Pure OLED", "Classic Cockpit", "Nordic Minimal")));
        assertEquals("Phantom Midnight", ThemeSpec.defaults().name);
        assertEquals(EnumSet.allOf(ThemeSpec.Layout.class), layouts);
        assertTrue(names.containsAll(java.util.Arrays.asList("PHANTOM", "MAP FIRST", "DESERT")));
        assertEquals(ThemeSpec.Layout.MAP_FIRST, find(ps, "MAP FIRST").layout);
        assertEquals(ThemeSpec.Layout.PRO, find(ps, "PHANTOM").layout);
    }

    private static ThemeSpec find(List<ThemeSpec> ps, String n) {
        for (ThemeSpec p : ps) if (p.name.equals(n)) return p;
        throw new AssertionError(n);
    }

    @Test public void everyPresetHasAtLeastOneVisibleCardAndAllCardsInOrder() {
        for (ThemeSpec p : ThemeSpec.presets()) {
            assertFalse(p.name, p.visibleCards().isEmpty());
            assertEquals(p.name, new HashSet<>(ThemeSpec.CARDS), new HashSet<>(p.order));
        }
    }

    @Test public void jsonRoundTripPreservesEverything() {
        ThemeSpec t = ThemeSpec.presets().get(5).copy();
        t.accent = 0xFF123456; t.size = 2; t.radius = 7; t.angle = 270; t.economy = true;
        t.hidden.add(ThemeSpec.MEDIA);
        ThemeSpec r = ThemeSpec.fromJson(t.toJson());
        assertEquals(t.name, r.name);
        assertEquals(t.layout, r.layout);
        assertEquals(t.bg1, r.bg1); assertEquals(t.bg2, r.bg2); assertEquals(t.accent, r.accent);
        assertEquals(t.size, r.size); assertEquals(t.radius, r.radius); assertEquals(t.angle, r.angle);
        assertEquals(t.order, r.order); assertEquals(t.hidden, r.hidden); assertEquals(t.economy, r.economy);
    }

    @Test public void importClampsAndSanitises() {
        ThemeSpec r = ThemeSpec.fromJson("{\"name\":\"X\\u0000Y\",\"radius\":999,\"size\":-5,\"angle\":100,"
                + "\"order\":[\"evil\",\"media\",\"media\",\"nav\"],\"hidden\":[\"map\",\"nav\",\"speed\",\"media\",\"favs\",\"clock\"],\"unknown\":{\"a\":1}}");
        assertEquals("XY", r.name);
        assertEquals(32, r.radius);
        assertEquals(0, r.size);
        assertEquals(90, r.angle);
        assertEquals(ThemeSpec.MEDIA, r.order.get(0));
        assertEquals(ThemeSpec.NAV, r.order.get(1));
        assertEquals(ThemeSpec.CARDS.size(), r.order.size());
        assertFalse("nav must stay visible when everything is hidden", r.hidden.contains(ThemeSpec.NAV));
        assertEquals(1, r.visibleCards().size());
    }

    @Test public void importRejectsMalformedInput() {
        String[] bad = {"", "[]", "{", "{\"accent\":\"red\"}", "{\"layout\":\"HACK\"}", "{\"bg1\":\"#12345\"}",
                "{\"a\":1} trailing", "nul"};
        for (String b : bad) {
            try { ThemeSpec.fromJson(b); fail("accepted: " + b); } catch (IllegalArgumentException expected) { }
        }
    }

    @Test public void importRejectsHugeOrDeepInput() {
        StringBuilder deep = new StringBuilder();
        for (int k = 0; k < 50; k++) deep.append('[');
        try { MiniJson.parse(deep.toString()); fail(); } catch (IllegalArgumentException expected) { }
        StringBuilder big = new StringBuilder("\"");
        for (int k = 0; k < MiniJson.MAX_CHARS; k++) big.append('a');
        try { MiniJson.parse(big.append('"').toString()); fail(); } catch (IllegalArgumentException expected) { }
    }

    @Test public void arabicThemeNameSurvivesJson() {
        ThemeSpec t = ThemeSpec.defaults();
        t.name = "ثيم الصحراء \"1\"";
        assertEquals(t.name, ThemeSpec.fromJson(t.toJson()).name);
    }

    @Test public void palettesAreReadableDayAndNight() {
        for (ThemeSpec p : ThemeSpec.presets()) {
            for (boolean day : new boolean[]{true, false}) {
                ThemeSpec.Palette pal = p.palette(day);
                int panel = ThemeSpec.Colors.opaque(pal.panel);
                assertTrue(p.name + " fg contrast", ThemeSpec.Colors.contrast(pal.fg, panel) >= 4.5);
                assertTrue(p.name + " accent contrast", ThemeSpec.Colors.contrast(pal.accent, panel) >= 2.9);
                assertTrue(p.name + " button text", ThemeSpec.Colors.contrast(pal.onAccent, pal.accent) >= 3.0);
                if (day) assertTrue(p.name + " day is bright", ThemeSpec.Colors.luminance(pal.bg1) > 0.5);
                else assertTrue(p.name + " night is dark", ThemeSpec.Colors.luminance(pal.bg1) < 0.2);
            }
        }
    }

    @Test public void economyModeFlattensGradient() {
        ThemeSpec t = ThemeSpec.defaults();
        assertNotEquals(t.palette(false).bg1, t.palette(false).bg2);
        t.economy = true;
        assertEquals(t.palette(false).bg1, t.palette(false).bg2);
    }

    @Test public void hexParsing() {
        assertEquals(0xFF62D7FF, ThemeSpec.Colors.parseHex("#62d7ff"));
        assertEquals("#62D7FF", ThemeSpec.Colors.hex(0xFF62D7FF));
    }

    @Test public void dockKeepsSettingsAndLimit() {
        ThemeSpec t = ThemeSpec.defaults();
        assertEquals(ThemeSpec.DOCK_MAX, t.visibleDock().size());
        assertTrue(t.visibleDock().contains(ThemeSpec.D_SETTINGS));
        t.dockHidden.addAll(ThemeSpec.DOCK_ALL);           // try to hide everything
        assertEquals(java.util.Collections.singletonList(ThemeSpec.D_SETTINGS), t.visibleDock());
        t = ThemeSpec.defaults();
        t.dock.remove(ThemeSpec.D_SETTINGS); t.dock.add(ThemeSpec.D_SETTINGS); // settings last
        assertTrue(t.visibleDock().contains(ThemeSpec.D_SETTINGS));
        assertEquals(ThemeSpec.DOCK_MAX, t.visibleDock().size());
    }

    @Test public void newFieldsRoundTripAndAreValidated() {
        ThemeSpec t = ThemeSpec.defaults();
        t.cluster = 2; t.mapSize = 0;
        java.util.Collections.swap(t.dock, 0, 3);
        t.dockHidden.add(ThemeSpec.D_PHONE);
        ThemeSpec r = ThemeSpec.fromJson(t.toJson());
        assertEquals(2, r.cluster); assertEquals(0, r.mapSize);
        assertEquals(t.dock, r.dock); assertEquals(t.dockHidden, r.dockHidden);
        ThemeSpec bad = ThemeSpec.fromJson("{\"cluster\":9,\"mapSize\":-3,\"dock\":[\"rm -rf\",\"nav\"],\"dockHidden\":[\"settings\",\"x\"]}");
        assertEquals(2, bad.cluster); assertEquals(0, bad.mapSize);
        assertEquals(ThemeSpec.D_NAV, bad.dock.get(0));
        assertEquals(ThemeSpec.DOCK_ALL.size(), bad.dock.size());
        assertTrue(bad.dockHidden.isEmpty());
        assertTrue(ThemeSpec.defaults().mapWeight() > 1.5f);
    }
}
