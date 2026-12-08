package sa.phantom.drive;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * PHANTOM DRIVE home screen. Single activity, views built in code, no external
 * libraries, no network calls, no analytics. Rebuilds its view tree in place
 * for theme / day-night / rotation changes (no activity restart).
 */
public class MainActivity extends Activity implements LocationListener {

    private static final int REQ_LOC = 11, REQ_VOICE = 12, REQ_LOGO = 13, REQ_EXPORT = 14, REQ_IMPORT = 15;
    private static final long STALE_MS = 12_000;

    private SharedPreferences prefs;
    private ThemeSpec spec;
    private ThemeSpec.Palette pal;
    private boolean day;
    private float ui = 1f;
    private boolean inFactory, inHub, inDrawer, inJournal, inDiag;
    private final TripSegmenter segmenter = new TripSegmenter();
    private JournalStore journal;
    private List<TripSegmenter.Trip> journalRows = new ArrayList<>();
    private long appStartedAt = SystemClock.elapsedRealtime();
    private static boolean crashHandlerInstalled;
    private boolean mapFailToastShown;
    private int factoryScroll;

    private LocationManager lm;
    private Location last;
    private long lastFix, lastLocSave;
    private boolean gpsRunning;
    private final SafetyManager safety = new SafetyManager();
    private boolean lockedShown; // lock state the current screen was built for
    private boolean animateNext;   // fade the next render in (theme / day-night / mode change)

    private Bitmap logo;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final List<TextView> timeViews = new ArrayList<>(), dateViews = new ArrayList<>(),
            ampmViews = new ArrayList<>(), hijriViews = new ArrayList<>(),
            speedViews = new ArrayList<>(), gpsViews = new ArrayList<>(), netViews = new ArrayList<>();
    private LiveMap liveMap;
    /** Design-system components for the current render (palette, scale, performance profile). */
    private PhantomUi u;
    private NavApps nav;
    private MediaHub media;
    private TripComputer trip;
    private long tripSavedAt;
    private final List<ClusterView> clusters = new ArrayList<>();
    private TextView mediaTitle, mediaSub, mediaTime;
    private ImageView mediaArt;
    private android.widget.ProgressBar mediaBar;
    private final List<TextView> playTiles = new ArrayList<>();
    private boolean mediaShownAvailable;
    private ScrollView factoryScrollView;

    private final SimpleDateFormat time24 = new SimpleDateFormat("HH:mm", Locale.forLanguageTag("ar-SA-u-nu-latn"));
    private final SimpleDateFormat time12 = new SimpleDateFormat("h:mm", Locale.forLanguageTag("ar-SA-u-nu-latn"));
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("EEEE d MMMM", Locale.forLanguageTag("ar-SA-u-nu-latn"));

    // ------------------------------------------------------------------ lifecycle
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("drive", MODE_PRIVATE);
        nav = new NavApps(this, prefs);
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        spec = loadSpec();
        loadLogo();
        installCrashLog();
        if (prefs.contains("clusterStyle")) { // 0.8.0 stored the cluster look outside the theme
            spec.cluster = Math.max(0, Math.min(2, prefs.getInt("clusterStyle", 0)));
            prefs.edit().remove("clusterStyle").putString("spec", spec.toJson()).apply();
        }
        media = new MediaHub(this, this::onMediaChanged);
        trip = TripComputer.fromJson(prefs.getString("trip", ""), System.currentTimeMillis());
        liveMap = new LiveMap(this);
        liveMap.setListener(new LiveMap.Listener() {
            @Override public void onMapLongPress(double lat, double lng) { pickedOnMap(lat, lng); }
            @Override public void onMapLoadFailed() {
                if (mapFailToastShown) return;
                mapFailToastShown = true;
                toast("تعذر تحميل الخريطة (غالباً لا يوجد إنترنت). الملاحة تعمل عبر " + nav.shortName());
            }
        });
        try { liveMap.setViewMode(LiveMap.ViewMode.valueOf(prefs.getString("mapView", "HEADING"))); }
        catch (IllegalArgumentException ignored) { }
        try {
            liveMap.setStart(Double.parseDouble(prefs.getString("lat", "24.7136")),
                    Double.parseDouble(prefs.getString("lng", "46.6753")), prefs.contains("lat"));
        } catch (NumberFormatException ignored) { }
        render();
        if (b == null && !isSplitHost() && perf().motion && !prefs.getBoolean("noSplash", false)) showSplash();
        if (isSplitHost()) handleSplitIntent(getIntent());
        else if (b == null && !autoSplitDone && splitEnabled() && prefs.getBoolean("autoSplit", false)) {
            // "System-like" boot: open dashboard + Google Maps side by side once per start.
            autoSplitDone = true;
            h.postDelayed(() -> startSplit("", false), 600);
        }
    }

    // ------------------------------------------------------------------ split screen
    private static final String EXTRA_SPLIT = "split_maps", EXTRA_Q = "q", EXTRA_NAV = "nav";
    private static boolean autoSplitDone;

    /** True for DriveActivity: a normal (non-HOME) task that may occupy one half of split-screen. */
    protected boolean isSplitHost() { return false; }

    private boolean splitEnabled() {
        return Build.VERSION.SDK_INT >= 24 && prefs.getBoolean("split2", false);
    }

    /** From the HOME screen: open the dashboard window, which then puts Google Maps beside itself. */
    private void startSplit(String q, boolean navigate) {
        Intent i = new Intent(this, DriveActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_SPLIT, true).putExtra(EXTRA_Q, q == null ? "" : q).putExtra(EXTRA_NAV, navigate);
        if (!tryStart(i)) openMapsDirect(q, navigate);
    }

    private void handleSplitIntent(Intent i) {
        if (i == null || !i.getBooleanExtra(EXTRA_SPLIT, false)) return;
        final String q = i.getStringExtra(EXTRA_Q);
        final boolean nav = i.getBooleanExtra(EXTRA_NAV, false);
        i.removeExtra(EXTRA_SPLIT);
        // Wait until our window is visible; the system then splits the screen for the adjacent launch.
        h.postDelayed(() -> {
            openMapsDirect(q, nav);
            h.postDelayed(() -> {
                if (Build.VERSION.SDK_INT >= 24 && !isFinishing() && !isInMultiWindowMode() && !prefs.getBoolean("splitHint", false)) {
                    prefs.edit().putBoolean("splitHint", true).apply();
                    toast("هذه الشاشة لم تقسّم تلقائياً — افتح التطبيقات الأخيرة واختر «تقسيم الشاشة» لـ PHANTOM");
                }
            }, 2500);
        }, 350);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Pick up theme changes made in the other window (home ↔ split dashboard).
        String saved = prefs.getString("spec", "");
        boolean specChanged = !saved.isEmpty() && !saved.equals(spec.toJson());
        if (specChanged) { try { spec = ThemeSpec.fromJson(saved); } catch (IllegalArgumentException ignored) { } }
        if (specChanged || computeDay() != day) render();
        liveMap.onResume();
        scheduleMediaTick();
        updateClock();
        scheduleMinute();
        startGps();
    }

    private boolean released;

    /** While Maps (or any app) covers PHANTOM, drop our view tree so Maps gets the memory. */
    @Override
    protected void onStop() {
        super.onStop();
        liveMap.onStop();
        media.stop();
        h.removeCallbacks(mediaTick);
        TripSegmenter.Trip partial = segmenter.flush(System.currentTimeMillis());
        if (partial != null) onTripFinished(partial);
        prefs.edit().putString("trip", trip.toJson()).apply();
        if (!isChangingConfigurations()) {
            released = true;
            clearViewRefs();
            setContentView(new View(this));
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        liveMap.onStart();
        media.setPreferredPackage(musicPackage());
        media.start();
        if (released) { released = false; render(); }
    }

    @Override
    protected void onDestroy() {
        if (liveMap != null) liveMap.onDestroy();
        io.shutdownNow();
        if (tts != null) { tts.shutdown(); tts = null; }
        super.onDestroy();
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        if (liveMap != null) liveMap.onLowMemory();
    }

    @Override
    protected void onPause() {
        super.onPause();
        liveMap.onPause();
        h.removeCallbacks(mediaTick);
        h.removeCallbacks(minuteTick);
        h.removeCallbacks(staleCheck);
        stopGps();
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        render();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        // HOME pressed while already in front: always return to the main dashboard.
        if (inSubScreen()) { closeSubScreens(); render(); }
        if (isSplitHost()) handleSplitIntent(i);
    }

    @Override
    public void onBackPressed() {
        if (inSubScreen()) { closeSubScreens(); render(); return; }
        // The split dashboard closes normally; the HOME screen ignores Back (avoids a black screen).
        if (isSplitHost()) finish();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // UI_HIDDEN is already handled in onStop (view tree released). Under real pressure,
        // let MapLibre drop its tile caches; the ≤256px logo stays (it is tiny).
        if (level >= TRIM_MEMORY_RUNNING_LOW && liveMap != null) liveMap.onLowMemory();
        if (level >= TRIM_MEMORY_UI_HIDDEN) iconCache.evictAll(); // icons are cheap to reload
    }

    // ------------------------------------------------------------------ state
    private ThemeSpec loadSpec() {
        String j = prefs.getString("spec", "");
        if (!j.isEmpty()) {
            try { return ThemeSpec.fromJson(j); } catch (IllegalArgumentException ignored) { }
        }
        // Migrate v0.1 preference (theme index + custom HEX accent).
        List<ThemeSpec> ps = ThemeSpec.presets();
        int idx = Math.max(0, Math.min(ps.size() - 1, prefs.getInt("theme", 0)));
        ThemeSpec t = ps.get(idx).copy();
        try {
            String c = prefs.getString("custom", "");
            if (!c.isEmpty()) t.accent = ThemeSpec.Colors.parseHex(c);
        } catch (IllegalArgumentException ignored) { }
        if (prefs.getBoolean("auto", false)) prefs.edit().putInt("daynight", SunTimes.AUTO).apply();
        return t;
    }

    private void apply(ThemeSpec t) {
        spec = t;
        animateNext = true;
        prefs.edit().putString("spec", t.toJson()).apply();
        render();
    }

    private boolean computeDay() {
        int mode = prefs.getInt("daynight", SunTimes.AUTO);
        Calendar c = Calendar.getInstance();
        double hour = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60.0;
        return SunTimes.isDay(mode, hour, riseSet(c));
    }

    private double[] riseSet(Calendar c) {
        if (!prefs.contains("lat")) return null;
        try {
            double lat = Double.parseDouble(prefs.getString("lat", "0"));
            double lng = Double.parseDouble(prefs.getString("lng", "0"));
            double tz = c.getTimeZone().getOffset(c.getTimeInMillis()) / 3_600_000.0;
            return SunTimes.compute(c.get(Calendar.DAY_OF_YEAR), lat, lng, tz);
        } catch (NumberFormatException e) { return null; }
    }

    // ------------------------------------------------------------------ timers
    private final Runnable minuteTick = new Runnable() {
        @Override public void run() {
            updateClock();
            if (computeDay() != day) { animateNext = true; render(); } // live day/night switch, no restart
            String ns = netState();
            for (TextView v : netViews) v.setText(ns);
            scheduleMinute();
        }
    };

    private void scheduleMinute() {
        h.removeCallbacks(minuteTick);
        long now = System.currentTimeMillis();
        h.postDelayed(minuteTick, 60_000 - now % 60_000 + 200);
    }

    private final Runnable staleCheck = new Runnable() {
        @Override public void run() {
            long age = SystemClock.elapsedRealtime() - lastFix;
            if (age > STALE_MS) {
                setSpeedText("—");
                updateClusters();
                setGpsText(gpsRunning ? "GPS • لا توجد إشارة حديثة" : gpsStateText());
            }
            refreshLockUi();
            feedSegmenter();
            if (gpsRunning) h.postDelayed(this, 4_000);
        }
    };

    private void updateClock() {
        Date now = new Date();
        boolean h24 = prefs.getBoolean("clock24", false);
        String t = (h24 ? time24 : time12).format(now);
        String ampm = h24 ? "" : (Calendar.getInstance().get(Calendar.AM_PM) == Calendar.AM ? "ص" : "م");
        String d = dateFmt.format(now);
        String hj = hijri(now);
        for (TextView v : timeViews) v.setText(t);
        for (TextView v : ampmViews) { v.setText(ampm); v.setVisibility(h24 ? View.GONE : View.VISIBLE); }
        for (TextView v : dateViews) v.setText(d);
        for (TextView v : hijriViews) { v.setText(hj); v.setVisibility(hj.isEmpty() ? View.GONE : View.VISIBLE); }
    }

    private Object hijriFmt;

    /** Umm al-Qura Hijri date via the platform ICU (Android 7+), offline. */
    private String hijri(Date d) {
        if (Build.VERSION.SDK_INT < 24) return "";
        try {
            if (hijriFmt == null) hijriFmt = new android.icu.text.SimpleDateFormat("d MMMM y",
                    new android.icu.util.ULocale("ar_SA@calendar=islamic-umalqura;numbers=latn"));
            return ((android.icu.text.SimpleDateFormat) hijriFmt).format(d) + " هـ";
        } catch (Throwable t) { return ""; }
    }

    // ------------------------------------------------------------------ units & widgets
    private void computeScale() {
        Configuration c = getResources().getConfiguration();
        float w = c.screenWidthDp, hh = c.screenHeightDp;
        float base = w >= hh ? Math.min(w / 1024f, hh / 600f) : Math.min(w / 600f, hh / 1024f);
        ui = Math.max(0.78f, Math.min(1.6f, base)) * spec.sizeScale();
    }

    private boolean landscape() {
        Configuration c = getResources().getConfiguration();
        return c.screenWidthDp >= c.screenHeightDp;
    }


    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    /** Drive Safety Manager verdict right now. */
    private boolean locked() { return safety.locked(SystemClock.elapsedRealtime()); }

    /** Safety: editing and complex menus are blocked while the vehicle is moving. */
    private boolean blockedWhileMoving() {
        if (locked()) { toast("توقف بأمان أولاً — هذا الخيار متاح أثناء التوقف فقط"); return true; }
        return false;
    }

    // ------------------------------------------------------------------ performance engine
    private PerformanceMode perf() {
        if (prefs.contains("perf")) return PerformanceMode.fromIndex(prefs.getInt("perf", 1));
        if (spec.economy) return PerformanceMode.ECO; // v0.5 "economy" setting
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am == null) return PerformanceMode.BALANCED;
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return PerformanceMode.defaultFor(am.isLowRamDevice(), mi.totalMem);
    }

    private boolean eco() { return perf() == PerformanceMode.ECO; }

    private void setPerf(PerformanceMode m) {
        ThemeSpec t = spec.copy();
        t.economy = m == PerformanceMode.ECO;
        prefs.edit().putInt("perf", m.ordinal()).apply();
        stopGps();
        animateNext = true;
        if (inFactory) applyKeepScroll(t); else apply(t);
        startGps();
    }

    private void perfMenu() {
        PerformanceMode cur = perf();
        String[] items = {
                "اقتصادي — أقل استهلاك: بلا خريطة حية ولا حركات، GPS كل 3 ثوانٍ",
                "متوازن (موصى به) — خريطة حية ثنائية الأبعاد وحركات خفيفة",
                "فائق — خريطة بمنظور 2.5D وإضاءة محيطية (للشاشات القوية)"};
        showRtl(dialog().setTitle("وضع الأداء").setSingleChoiceItems(items, cur.ordinal(), (d, j) -> {
            d.dismiss();
            setPerf(PerformanceMode.fromIndex(j));
        }));
    }

    // ------------------------------------------------------------------ drive mode
    /** Simplified driving screen: manual, or automatic while the Safety Manager reports movement. */
    private boolean driveMode() {
        return prefs.getBoolean("driveMode", false) || prefs.getBoolean("driveModeAuto", false) && locked();
    }

    private String netState() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.Network n = cm == null ? null : cm.getActiveNetwork();
            android.net.NetworkCapabilities c = n == null ? null : cm.getNetworkCapabilities(n);
            boolean ok = c != null && c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            return ok ? "● متصل" : "○ دون إنترنت";
        } catch (Exception e) { return ""; }
    }

    private AlertDialog.Builder dialog() {
        // Material (not DeviceDefault): some head-unit vendors restyle DeviceDefault into
        // light-grey dialogs with white text, which is unreadable.
        return new AlertDialog.Builder(this, day
                ? android.R.style.Theme_Material_Light_Dialog_Alert
                : android.R.style.Theme_Material_Dialog_Alert);
    }

    private void showRtl(AlertDialog.Builder b) {
        AlertDialog d = b.create();
        d.show();
        Window w = d.getWindow();
        if (w != null) w.getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    }

    interface Input { void done(String s); }

    private void ask(String title, String value, final Input input) {
        if (blockedWhileMoving()) return;
        final EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(value);
        e.setSelection(e.getText().length());
        e.setTextDirection(View.TEXT_DIRECTION_ANY_RTL);
        e.setPadding(u.rawDp(20), u.rawDp(14), u.rawDp(20), u.rawDp(14));
        showRtl(dialog().setTitle(title).setView(e)
                .setNegativeButton("إلغاء", null)
                .setPositiveButton("حفظ / متابعة", (d, w) -> {
                    String s = e.getText().toString().trim();
                    if (!s.isEmpty()) input.done(s);
                }));
    }

    // ------------------------------------------------------------------ render
    private void clearViewRefs() {
        timeViews.clear(); dateViews.clear(); ampmViews.clear(); hijriViews.clear();
        speedViews.clear(); gpsViews.clear(); netViews.clear(); factoryScrollView = null;
        clusters.clear(); playTiles.clear(); drawerAdapter = null;
        mediaTitle = null; mediaSub = null; mediaTime = null; mediaArt = null; mediaBar = null;
    }

    private void render() {
        day = computeDay();
        pal = spec.palette(day);
        if (eco()) pal.bg2 = pal.bg1; // ECO: flat background, no gradient work
        computeScale();
        u = new PhantomUi(this, ui, pal, spec.radius, eco(), perf().motion, perf().ambient, day);
        clearViewRefs();
        lockedShown = locked();
        if (liveMap != null) liveMap.setPitch(mapPitch());

        Window w = getWindow();
        w.setStatusBarColor(pal.bg1);
        w.setNavigationBarColor(pal.bg1);
        View decor = w.getDecorView();
        int flags = decor.getSystemUiVisibility();
        boolean lightBars = ThemeSpec.Colors.luminance(pal.bg1) >= 0.5;
        flags = lightBars ? flags | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : flags & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        decor.setSystemUiVisibility(flags);

        FrameLayout outer = new FrameLayout(this);
        outer.setFitsSystemWindows(true);
        GradientDrawable bg = new GradientDrawable(u.orientation(spec.angle), new int[]{pal.bg1, pal.bg2});
        outer.setBackground(bg);
        outer.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        View content = inFactory ? buildFactory() : inHub ? buildHub() : inDrawer ? buildDrawer()
                : inJournal ? buildJournal() : inDiag ? buildDiag() : buildHome();
        outer.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(outer);
        if (animateNext && perf().motion) {
            content.setAlpha(0f);
            content.animate().alpha(1f).setDuration(180).start();
        }
        animateNext = false;
        updateClock();
        updateSpeed();
        if (!inSubScreen()) onMediaChanged();
    }

    // ------------------------------------------------------------------ home
    private View buildHome() {
        LinearLayout root = u.column();
        root.setPadding(u.dp(10), u.dp(2), u.dp(10), u.dp(6));
        List<String> cards = new ArrayList<>(spec.visibleCards());
        if (!perf().liveMap) cards.remove(ThemeSpec.MAP); // ECO: no live map, saves GPU and data
        if (cards.isEmpty()) cards = new ArrayList<>(Collections.singletonList(ThemeSpec.NAV));
        boolean land = landscape();

        // Header: logo · car name · GPS state · (time when no clock card)
        LinearLayout bar = u.row();
        if (logo != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(logo);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setContentDescription("شعار السيارة");
            bar.addView(iv, new LinearLayout.LayoutParams(u.dp(40), u.dp(40)));
        }
        TextView brand = u.text(prefs.getString("car", "PHANTOM DRIVE"), 18, pal.fg);
        brand.setTypeface(PhantomUi.MEDIUM);
        brand.setLetterSpacing(0.04f);
        brand.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        bar.addView(brand, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView net = u.text(netState(), 12, pal.muted);
        netViews.add(net);
        bar.addView(net);
        TextView gpsChip = u.text(gpsStateText(), 12, pal.muted);
        gpsViews.add(gpsChip);
        bar.addView(gpsChip);
        if (locked()) {
            TextView lk = u.text("وضع القيادة", 12, pal.onAccent);
            lk.setBackground(u.shape(pal.accent, 0, 10));
            bar.addView(lk);
        }
        if (!cards.contains(ThemeSpec.CLOCK)) {
            TextView clock = u.text("—", 20, pal.fg);
            clock.setTypeface(PhantomUi.MEDIUM);
            timeViews.add(clock);
            bar.addView(clock);
            TextView ap = u.text("", 13, pal.muted);
            ampmViews.add(ap);
            bar.addView(ap);
        }
        u.add(root, bar);

        View area = driveMode() ? driveArea(land) : arrange(cards, land);
        root.addView(area, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Dock — always visible so settings and apps are never lost.
        List<String> dockIds = spec.visibleDock();
        TextView[] dockTiles = new TextView[dockIds.size()];
        for (int k = 0; k < dockTiles.length; k++) dockTiles[k] = dockTile(dockIds.get(k));
        u.add(root, u.buttonRow(dockTiles));
        return root;
    }

    private int dockIcon(String id) {
        switch (id) {
            case ThemeSpec.D_APPS: return R.drawable.ic_apps;
            case ThemeSpec.D_PHONE: return R.drawable.ic_phone;
            case ThemeSpec.D_NAV: return R.drawable.ic_navigation;
            case ThemeSpec.D_HUB: return R.drawable.ic_place;
            case ThemeSpec.D_THEMES: return R.drawable.ic_palette;
            case ThemeSpec.D_MUSIC: return R.drawable.ic_play;
            case ThemeSpec.D_VOICE: return R.drawable.ic_mic;
            default: return R.drawable.ic_settings;
        }
    }

    private TextView dockTile(String id) {
        Runnable r;
        switch (id) {
            case ThemeSpec.D_APPS: r = this::openDrawer; break;
            case ThemeSpec.D_PHONE: r = this::phone; break;
            case ThemeSpec.D_NAV: r = () -> openMaps("", false); break;
            case ThemeSpec.D_HUB: r = this::openHub; break;
            case ThemeSpec.D_THEMES: r = this::openFactory; break;
            case ThemeSpec.D_MUSIC: r = () -> chooseApp("music", "اختر مشغل الموسيقى", false); break;
            case ThemeSpec.D_VOICE: r = this::voice; break;
            default: r = this::settings;
        }
        return u.tile(dockIcon(id), ThemeSpec.dockName(id), ThemeSpec.D_NAV.equals(id), r);
    }

    private View arrange(List<String> ids, boolean land) {
        ThemeSpec.Layout L = spec.layout;
        if (!land) {
            // Portrait: stacked cards (GRID uses two columns), scrollable.
            LinearLayout col = u.column();
            if (L == ThemeSpec.Layout.GRID) {
                for (int k = 0; k < ids.size(); k += 2) {
                    LinearLayout r = u.row();
                    r.setGravity(Gravity.TOP);
                    for (int j = k; j < Math.min(k + 2, ids.size()); j++) {
                        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                        p.setMargins(u.dp(5), u.dp(5), u.dp(5), u.dp(5));
                        r.addView(card(ids.get(j), false, true, false), p);
                    }
                    u.add(col, r);
                }
            } else {
                for (int k = 0; k < ids.size(); k++)
                    u.add(col, card(ids.get(k), k == 0 && (L == ThemeSpec.Layout.MAP_FIRST || L == ThemeSpec.Layout.PRO), false, false));
            }
            ScrollView sc = new ScrollView(this);
            sc.addView(col);
            return sc;
        }
        LinearLayout area;
        switch (L) {
            case PRO: {
                // Hero map (or first card) + a slim information column.
                area = u.row();
                String hero = ids.contains(ThemeSpec.MAP) ? ThemeSpec.MAP : ids.get(0);
                u.weighted(area, card(hero, true, false, true), spec.mapWeight());
                List<String> rest = new ArrayList<>(ids);
                rest.remove(hero);
                if (!rest.isEmpty()) {
                    LinearLayout side = u.column();
                    for (int k = 0; k < rest.size() && k < 3; k++) {
                        String id = rest.get(k);
                        u.weighted(side, card(id, false, true, true), ThemeSpec.CLOCK.equals(id) ? 1.15f : 1f);
                    }
                    u.weighted(area, side, 1);
                }
                return area;
            }
            case MAP_FIRST: {
                area = u.column();
                u.weighted(area, card(ids.get(0), true, false, true), 1.7f);
                if (ids.size() > 1) {
                    LinearLayout bottom = u.row();
                    for (int k = 1; k < ids.size() && k < 4; k++) u.weighted(bottom, card(ids.get(k), false, true, true), 1);
                    u.weighted(area, bottom, 1);
                }
                return area;
            }
            case DASH: {
                area = u.row();
                LinearLayout left = u.column(), right = u.column();
                for (int k = 1; k < ids.size(); k++) {
                    LinearLayout target = (k % 2 == 1) ? right : left; // RTL: "right" is visually first
                    u.weighted(target, card(ids.get(k), false, true, true), 1);
                }
                if (right.getChildCount() > 0) u.weighted(area, right, 1);
                u.weighted(area, card(ids.get(0), true, false, true), 1.35f);
                if (left.getChildCount() > 0) u.weighted(area, left, 1);
                return area;
            }
            case GRID: {
                area = u.column();
                int cols = ids.size() <= 4 ? 2 : 3;
                for (int k = 0; k < ids.size(); k += cols) {
                    LinearLayout r = u.row();
                    for (int j = k; j < k + cols; j++) {
                        if (j < ids.size()) u.weighted(r, card(ids.get(j), false, true, true), 1);
                        else u.weighted(r, new View(this), 1);
                    }
                    u.weighted(area, r, 1);
                }
                return area;
            }
            case MINIMAL: {
                area = u.row();
                for (int k = 0; k < ids.size() && k < 3; k++) u.weighted(area, card(ids.get(k), k == 0, false, true), k == 0 ? 1.3f : 1);
                return area;
            }
            case SPLIT:
            default: {
                area = u.row();
                u.weighted(area, card(ids.get(0), true, false, true), 1.45f);
                if (ids.size() > 1) {
                    LinearLayout side = u.column();
                    for (int k = 1; k < ids.size(); k++) u.weighted(side, card(ids.get(k), false, ids.size() > 3, true), 1);
                    u.weighted(area, side, 1);
                }
                return area;
            }
        }
    }

    /** A card is a scroll-safe panel so content never clips on 1024x600 screens. */
    private View card(String id, boolean big, boolean compact, boolean fill) {
        if (ThemeSpec.MAP.equals(id)) {
            View m = mapCard(big);
            if (m != null) return m;
            id = ThemeSpec.NAV; // map unavailable on this unit: show navigation controls instead
        }
        LinearLayout c = u.column();
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(u.dp(12), u.dp(8), u.dp(12), u.dp(8));
        switch (id) {
            case ThemeSpec.NAV: navCard(c, big, compact); break;
            case ThemeSpec.SPEED: speedCard(c, big, compact); break;
            case ThemeSpec.MEDIA: mediaCard(c, compact); break;
            case ThemeSpec.FAVS: favCard(c, compact); break;
            default: clockCard(c, big); break;
        }
        boolean minimal = spec.layout == ThemeSpec.Layout.MINIMAL;
        int fill2 = minimal ? ThemeSpec.Colors.withAlpha(pal.panel, 0x40) : pal.panel;
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(fill);
        sc.setVerticalScrollBarEnabled(false);
        sc.setBackground(u.panelBg(fill2, minimal ? 0 : ThemeSpec.Colors.withAlpha(pal.stroke, 0x30)));
        sc.addView(c, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sc;
    }

    /** Simplified driving screen: map (if enabled) + six very large commands. */
    private View driveArea(boolean land) {
        LinearLayout area = land ? u.row() : u.column();
        View map = perf().liveMap ? mapCard(true) : null;
        if (map != null) u.weighted(area, map, land ? 1.5f : 1.2f);
        else {
            LinearLayout sc = u.column();
            sc.setGravity(Gravity.CENTER);
            sc.setBackground(u.panelBg(pal.panel, 0));
            TextView sv = u.text("—", 120, pal.fg);
            sv.setTypeface(PhantomUi.LIGHT);
            speedViews.add(sv);
            sc.addView(sv);
            sc.addView(u.text("كم/س", 16, pal.muted));
            u.weighted(area, sc, 1.2f);
        }
        LinearLayout grid = u.column();
        final String[] sug = suggestion();
        TextView[][] t = {
                {u.bigTile(R.drawable.ic_home, "المنزل", () -> savedPlace("home", "المنزل")),
                 u.bigTile(R.drawable.ic_work, "العمل", () -> savedPlace("work", "العمل"))},
                {u.bigTile(R.drawable.ic_mic, "صوت", this::voice),
                 sug != null ? u.bigTile(R.drawable.ic_star, sug[0], () -> navigateTo(sug[0], sug[1]))
                             : u.bigTile(R.drawable.ic_fuel, "وقود", () -> openMaps("محطات وقود", false))},
                {u.bigTile(R.drawable.ic_play, "تشغيل/إيقاف", this::mediaPlayPause),
                 u.bigTile(R.drawable.ic_next, "التالي", this::mediaNext)}};
        for (TextView[] r : t) {
            LinearLayout lr = u.row();
            for (TextView b : r) u.weighted(lr, b, 1);
            u.weighted(grid, lr, 1);
        }
        u.weighted(area, grid, 1);
        return area;
    }

    /** Live map with driving overlays: speed, follow/zoom, and one-tap destinations. */
    private View mapCard(boolean big) {
        if (liveMap == null || !perf().liveMap) return null;
        View mv = liveMap.obtain(!day);
        if (mv == null) return null;
        FrameLayout f = new FrameLayout(this);
        f.setBackground(u.shape(pal.panel, ThemeSpec.Colors.withAlpha(pal.stroke, 0x30), spec.radius));
        f.setClipToOutline(true);
        f.setMinimumHeight(u.dp(340));
        f.addView(mv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        int wrap = ViewGroup.LayoutParams.WRAP_CONTENT;

        // Speed bubble (top-start)
        LinearLayout sp = u.column();
        sp.setGravity(Gravity.CENTER);
        sp.setBackground(u.shape(0xD90B1220, 0, 18));
        sp.setPadding(u.dp(14), u.dp(6), u.dp(14), u.dp(8));
        TextView speed = u.text("—", 40, 0xFFFFFFFF);
        speed.setTypeface(PhantomUi.LIGHT);
        speedViews.add(speed);
        sp.addView(speed);
        TextView unit = u.text("كم/س", 12, 0xB3FFFFFF);
        unit.setPadding(0, 0, 0, 0);
        sp.addView(unit);
        f.addView(sp, u.at(Gravity.TOP | Gravity.START, wrap, wrap, u.dp(10)));

        // Map controls (top-end)
        LinearLayout ctl = u.column();
        ctl.addView(u.pill(R.drawable.ic_explore, "", false, this::cycleMapView));
        View gap0 = new View(this); ctl.addView(gap0, new LinearLayout.LayoutParams(1, u.dp(6)));
        if (big) {
            ctl.addView(u.pill(R.drawable.ic_layers, mapPitch() > 0 ? "3D" : "2D", false, this::toggle3d));
            View gap3 = new View(this); ctl.addView(gap3, new LinearLayout.LayoutParams(1, u.dp(6)));
        }
        ctl.addView(u.pill(R.drawable.ic_my_location, "", false, () -> liveMap.recenter()));
        View gap1 = new View(this); ctl.addView(gap1, new LinearLayout.LayoutParams(1, u.dp(6)));
        ctl.addView(u.pill(R.drawable.ic_add, "", false, () -> liveMap.zoom(true)));
        View gap2 = new View(this); ctl.addView(gap2, new LinearLayout.LayoutParams(1, u.dp(6)));
        ctl.addView(u.pill(R.drawable.ic_remove, "", false, () -> liveMap.zoom(false)));
        f.addView(ctl, u.at(Gravity.TOP | Gravity.END, wrap, wrap, u.dp(10)));

        if (!hasGpsPermission()) {
            f.addView(u.pill(R.drawable.ic_my_location, "تفعيل الموقع لعرض مكانك", true, this::requestGps),
                    u.at(Gravity.CENTER, wrap, wrap, u.dp(10)));
        }

        // Destinations (bottom)
        LinearLayout bottom = u.row();
        final String[] sug = suggestion();
        List<TextView> pills = new ArrayList<>();
        if (sug != null) {
            TextView sugPill = u.pill(R.drawable.ic_star, sug[0], true, () -> navigateTo(sug[0], sug[1]));
            sugPill.setOnLongClickListener(v -> suggestionMenu(sug));
            pills.add(sugPill);
        }
        pills.add(u.pill(R.drawable.ic_place, big ? "الوجهات" : "", false, this::openHub));
        pills.add(u.pill(R.drawable.ic_mic, big ? "صوت" : "", false, this::voice));
        pills.add(u.pill(R.drawable.ic_home, big ? "المنزل" : "", false, () -> savedPlace("home", "المنزل")));
        pills.add(u.pill(R.drawable.ic_work, big ? "العمل" : "", false, () -> savedPlace("work", "العمل")));
        if (big) pills.add(u.pill(R.drawable.ic_fuel, "", false, () -> openMaps("محطات وقود", false)));
        for (TextView t : pills) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(wrap, wrap);
            lp.setMarginEnd(u.dp(6));
            bottom.addView(t, lp);
        }
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(bottom);
        f.addView(hs, u.at(Gravity.BOTTOM | Gravity.START, wrap, wrap, u.dp(10)));
        return f;
    }

    private void navCard(LinearLayout c, boolean big, boolean compact) {
        u.add(c, u.title("الملاحة • " + nav.shortName()));
        final String[] sug = suggestion();
        if (sug != null) {
            TextView sb = u.button(sug[0] + " — انطلق", true, () -> navigateTo(sug[0], sug[1]));
            sb.setOnLongClickListener(v -> suggestionMenu(sug));
            Drawable st = u.icon(R.drawable.ic_star, pal.onAccent, 20);
            if (st != null) { sb.setCompoundDrawablesRelative(st, null, null, null); sb.setCompoundDrawablePadding(u.dp(6)); }
            if (big) sb.setMinHeight(u.dp(60));
            u.add(c, sb);
            u.add(c, u.text(sug[2] + " • اضغط مطولاً للخيارات", 11, pal.muted));
        }
        TextView open = u.button("فتح " + nav.shortName(), sug == null, () -> openMaps("", false));
        u.add(c, u.button("مركز الملاحة", false, this::openHub));
        if (big && sug == null) open.setMinHeight(u.dp(60));
        u.add(c, open);
        u.add(c, u.buttonRow(
                u.tile(R.drawable.ic_home, "المنزل", false, () -> savedPlace("home", "المنزل")),
                u.tile(R.drawable.ic_work, "العمل", false, () -> savedPlace("work", "العمل")),
                u.tile(R.drawable.ic_search, "بحث", false, () -> ask("الوجهة (عنوان أو إحداثيات)", "", s -> navigateTo(null, s)))));
        if (!compact) u.add(c, u.buttonRow(
                u.tile(R.drawable.ic_mic, "صوت", false, this::voice),
                u.tile(R.drawable.ic_fuel, "وقود", false, () -> openMaps("محطات وقود", false)),
                u.tile(R.drawable.ic_parking, "موقفي", false, this::parkingMenu)));
    }

    /** Phantom Digital Cluster: real GPS speed, heading, signal quality and trip computer only. */
    private void speedCard(LinearLayout c, boolean big, boolean compact) {
        u.add(c, u.title("العدادات"));
        ClusterView cv = new ClusterView(this);
        cv.setColors(pal.fg, pal.muted, pal.accent);
        cv.setStyle(spec.cluster);
        clusters.add(cv);
        c.addView(cv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, u.dp(big ? 300 : compact ? 170 : 220)));
        if (!compact) u.add(c, u.buttonRow(
                u.button("تصفير الرحلة", false, () -> {
                    trip.reset(System.currentTimeMillis());
                    prefs.edit().putString("trip", trip.toJson()).apply();
                    updateClusters();
                    toast("تم تصفير عداد الرحلة");
                }),
                u.button(ClusterView.STYLE_NAMES[spec.cluster], false, this::cycleClusterStyle)));
        if (!hasGpsPermission()) u.add(c, u.button("تفعيل قراءة الموقع", false, this::requestGps));
        else if (!providerEnabled()) u.add(c, u.button("تشغيل الموقع", false, () -> system(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
    }

    private void mediaCard(LinearLayout c, boolean compact) {
        mediaShownAvailable = media.available();
        if (media.available()) {
            LinearLayout np = u.row();
            mediaArt = new ImageView(this);
            mediaArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
            mediaArt.setBackground(u.shape(ThemeSpec.Colors.withAlpha(pal.fg, 0x14), 0, 10));
            mediaArt.setClipToOutline(true);
            mediaArt.setContentDescription("غلاف الألبوم");
            np.addView(mediaArt, new LinearLayout.LayoutParams(u.dp(compact ? 48 : 64), u.dp(compact ? 48 : 64)));
            LinearLayout tx = u.column();
            mediaTitle = u.text("", compact ? 15 : 17, pal.fg);
            mediaTitle.setTypeface(PhantomUi.MEDIUM);
            mediaTitle.setGravity(Gravity.START);
            mediaTitle.setSingleLine(true);
            mediaTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            mediaSub = u.text("", 13, pal.muted);
            mediaSub.setGravity(Gravity.START);
            mediaSub.setSingleLine(true);
            mediaSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tx.addView(mediaTitle);
            tx.addView(mediaSub);
            np.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            u.add(c, np);
            mediaBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            mediaBar.setMax(1000);
            mediaBar.setProgressTintList(android.content.res.ColorStateList.valueOf(pal.accent));
            mediaBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(ThemeSpec.Colors.withAlpha(pal.fg, 0x30)));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, u.dp(6));
            bp.setMargins(u.dp(6), u.dp(4), u.dp(6), 0);
            c.addView(mediaBar, bp);
            mediaTime = u.text("", 11, pal.muted);
            mediaTime.setGravity(Gravity.END);
            mediaTime.setTextDirection(View.TEXT_DIRECTION_LTR);
            u.add(c, mediaTime);
        } else {
            u.add(c, u.title("الوسائط"));
            if (!media.hasAccess() && !compact && !prefs.getBoolean("mediaAskOff", false))
                u.add(c, u.button("عرض اسم الأغنية والغلاف", false, this::mediaAccessDialog));
            else if (media.hasAccess()) u.add(c, u.text("لا يوجد تشغيل حالياً", 13, pal.muted));
        }
        TextView pt = u.tile(media.playing ? R.drawable.ic_pause : R.drawable.ic_play, "", true, this::mediaPlayPause);
        playTiles.add(pt);
        u.add(c, u.buttonRow(
                u.tile(R.drawable.ic_prev, "", false, this::mediaPrevious),
                pt,
                u.tile(R.drawable.ic_next, "", false, this::mediaNext)));
        u.add(c, u.buttonRow(
                u.tile(R.drawable.ic_vol_down, "", false, () -> volume(AudioManager.ADJUST_LOWER)),
                u.tile(R.drawable.ic_vol_up, "", false, () -> volume(AudioManager.ADJUST_RAISE)),
                u.tile(R.drawable.ic_apps, compact ? "" : "المشغّل", false, () -> chooseApp("music", "اختر مشغل الموسيقى", false))));
    }

    private void favCard(LinearLayout c, boolean compact) {
        u.add(c, u.title("المفضلة"));
        List<Favorites.Item> favs = Favorites.parse(prefs.getString("favs", ""));
        if (favs.isEmpty()) u.add(c, u.text("أضف وجهاتك المتكررة للوصول بلمسة واحدة", 13, pal.muted));
        int max = compact ? 2 : 4;
        for (int k = 0; k < favs.size() && k < max; k += 2) {
            final Favorites.Item a = favs.get(k);
            TextView ba = u.button(a.name, false, () -> navigateTo(a.name, a.query));
            if (k + 1 < favs.size() && k + 1 < max) {
                final Favorites.Item b = favs.get(k + 1);
                u.add(c, u.buttonRow(ba, u.button(b.name, false, () -> navigateTo(b.name, b.query))));
            } else u.add(c, u.buttonRow(ba));
        }
        u.add(c, u.button(favs.size() > max ? "كل المفضلة (" + favs.size() + ")" : "إدارة المفضلة", false, this::favoritesMenu));
    }

    private void clockCard(LinearLayout c, boolean big) {
        LinearLayout tr = u.row();
        tr.setGravity(Gravity.CENTER);
        TextView t = u.text("—", big ? 104 : 64, pal.fg);
        t.setTypeface(PhantomUi.LIGHT);
        t.setTextDirection(View.TEXT_DIRECTION_LTR);
        timeViews.add(t);
        TextView ap = u.text("", big ? 26 : 18, pal.accent);
        ap.setTypeface(PhantomUi.MEDIUM);
        ampmViews.add(ap);
        tr.addView(t);
        tr.addView(ap);
        u.add(c, tr);
        TextView d = u.text("", 16, pal.fg);
        d.setTypeface(PhantomUi.MEDIUM);
        dateViews.add(d);
        u.add(c, d);
        TextView hj = u.text("", 14, pal.muted);
        hijriViews.add(hj);
        u.add(c, hj);
        Calendar cal = Calendar.getInstance();
        double[] rs = riseSet(cal);
        if (rs != null) u.add(c, u.text("الشروق " + hm12(rs[0]) + "   •   الغروب " + hm12(rs[1]), 12, pal.muted));
    }

    private String hm12(double h) {
        int m = (int) Math.round(h * 60) % (24 * 60);
        int hh = m / 60, mm = m % 60;
        if (prefs.getBoolean("clock24", false)) return String.format(Locale.ROOT, "%02d:%02d", hh, mm);
        return String.format(Locale.ROOT, "%d:%02d %s", hh % 12 == 0 ? 12 : hh % 12, mm, hh < 12 ? "ص" : "م");
    }

    // ------------------------------------------------------------------ navigation
    private boolean tryStart(Intent i) {
        try { startActivity(i); return true; }
        catch (ActivityNotFoundException | SecurityException e) { return false; }
    }

    /** Maps accelerator: no window transition animation, so Maps appears instantly. */
    private boolean tryStartFast(Intent i) {
        try { startActivity(i, ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle()); return true; }
        catch (ActivityNotFoundException | SecurityException e) { return false; }
    }

    /** Weak head unit (≤3GB RAM or low-RAM flag): split-screen off by default, Maps gets the whole GPU. */
    private boolean weakDevice() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am == null) return false;
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return am.isLowRamDevice() || mi.totalMem < 3_200_000_000L;
    }

    // ------------------------------------------------------------------ smart navigation
    /** Navigate and remember the trip (locally) so PHANTOM can suggest it next time. */
    private void navigateTo(String name, String q) {
        if (q == null || q.trim().isEmpty()) return;
        List<SmartNav.Entry> hist = SmartNav.parse(prefs.getString("history", ""));
        Calendar c = Calendar.getInstance();
        SmartNav.record(hist, name, q, System.currentTimeMillis(), c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.DAY_OF_WEEK));
        prefs.edit().putString("history", SmartNav.write(hist)).apply();
        openMaps(q, true);
    }

    /** {name, query} of the most likely destination now, or null. Learned first, then simple rules. */
    /** {name, query, reason} of the most likely destination now, or null (disabled / dismissed / none). */
    private String[] suggestion() {
        if (prefs.getBoolean("smartOff", false)) return null;
        Calendar c = Calendar.getInstance();
        int hour = c.get(Calendar.HOUR_OF_DAY), dow = c.get(Calendar.DAY_OF_WEEK);
        String[] r = null;
        SmartNav.Entry e = SmartNav.suggest(SmartNav.parse(prefs.getString("history", "")), System.currentTimeMillis(), hour, dow);
        if (e != null) r = new String[]{e.name, e.query, SmartNav.REASON_LEARNED};
        else {
            boolean weekend = SmartNav.weekend(dow);
            String work = prefs.getString("work", ""), home = prefs.getString("home", "");
            if (!weekend && hour >= 6 && hour < 10 && !work.isEmpty()) r = new String[]{"العمل", work, "صباح يوم عمل"};
            else if (hour >= 15 && hour < 23 && !home.isEmpty()) r = new String[]{"المنزل", home, "العودة إلى المنزل مساءً"};
        }
        if (r != null && dismissKey(r[1]).equals(prefs.getString("sugDismiss", ""))) return null;
        return r;
    }

    /** A dismissal lasts for the current time slot of today only. */
    private String dismissKey(String q) {
        Calendar c = Calendar.getInstance();
        return q + "|" + c.get(Calendar.DAY_OF_YEAR) + "|" + SmartNav.bucket(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.DAY_OF_WEEK));
    }

    /** Long-press on any suggestion: why, not now, turn off, forget learning. */
    private boolean suggestionMenu(final String[] sug) {
        showRtl(dialog().setTitle("اقتراح: " + sug[0]).setMessage("السبب: " + sug[2]
                        + "\n\nالاقتراحات محلية بالكامل: قواعد بسيطة وإحصاء رحلاتك على هذه الشاشة فقط، وليست ذكاءً اصطناعياً سحابياً. لا يُفتح أي تطبيق دون ضغطك.")
                .setPositiveButton("ليس الآن", (d, w) -> { prefs.edit().putString("sugDismiss", dismissKey(sug[1])).apply(); render(); })
                .setNeutralButton("إيقاف الاقتراحات", (d, w) -> { prefs.edit().putBoolean("smartOff", true).apply(); toast("أُوقفت الاقتراحات — تُعاد من الإعدادات"); render(); })
                .setNegativeButton("مسح سجل التعلم", (d, w) -> { prefs.edit().remove("history").apply(); toast("مُسح سجل التعلم"); render(); }));
        return true;
    }

    private void handleVoice(String said) {
        List<Favorites.Item> favs = Favorites.parse(prefs.getString("favs", ""));
        List<String> names = new ArrayList<>();
        for (Favorites.Item f : favs) names.add(f.name);
        SmartNav.Command cmd = SmartNav.parseVoice(said, names);
        switch (cmd.kind) {
            case HOME: reply("إلى المنزل"); savedPlace("home", "المنزل"); break;
            case WORK: reply("إلى العمل"); savedPlace("work", "العمل"); break;
            case PARKING: {
                ParkingSpot ps = ParkingSpot.parse(prefs.getString("parking", ""));
                if (ps == null) toast("لا يوجد موقع وقوف محفوظ"); else { reply("إلى سيارتك"); openMaps(ps.query(), true); }
                break;
            }
            case FUEL: reply("أقرب محطات الوقود"); openMaps("محطات وقود", false); break;
            case OPEN_MAPS: reply("فتح " + nav.shortName()); openMaps("", false); break;
            case OPEN_APPS: openDrawer(); break;
            case PLAY: if (!media.playing) mediaPlayPause(); break;
            case PAUSE: if (media.playing || !media.available()) mediaPlayPause(); break;
            case NEXT: mediaNext(); break;
            case PREVIOUS: mediaPrevious(); break;
            case VOLUME_UP: volume(AudioManager.ADJUST_RAISE); volume(AudioManager.ADJUST_RAISE); break;
            case VOLUME_DOWN: volume(AudioManager.ADJUST_LOWER); volume(AudioManager.ADJUST_LOWER); break;
            case NIGHT_MODE: prefs.edit().putInt("daynight", SunTimes.NIGHT).apply(); animateNext = true; render(); reply("الوضع الليلي"); break;
            case DAY_MODE: prefs.edit().putInt("daynight", SunTimes.DAY).apply(); animateNext = true; render(); reply("الوضع النهاري"); break;
            case FAVORITE:
                for (Favorites.Item f : favs) if (f.name.equals(cmd.text)) { navigateTo(f.name, f.query); return; }
                break;
            default:
                if (cmd.text.isEmpty()) toast("لم أفهم الوجهة، حاول مرة أخرى"); else navigateTo(null, cmd.text);
        }
    }

    private void adjacentIfSplit(Intent i) {
        // Official multi-window API (FLAG_ACTIVITY_LAUNCH_ADJACENT). Android 12L+ can enter
        // split-screen from full screen; older versions only when already split.
        if (Build.VERSION.SDK_INT >= 24 && (isInMultiWindowMode() || (isSplitHost() && Build.VERSION.SDK_INT >= 32)))
            i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT | Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private void openMaps(String q, boolean navigate) {
        if (!isSplitHost() && splitEnabled()) { startSplit(q, navigate); return; }
        openMapsDirect(q, navigate);
    }


    private void navAppMenu() {
        final String[] items = new String[NavQuery.APP_PACKAGES.length];
        int cur = 0;
        for (int k = 0; k < items.length; k++) {
            items[k] = NavQuery.APP_NAMES[k] + (nav.installed(NavQuery.APP_PACKAGES[k]) ? "" : " — غير مثبت");
            if (NavQuery.APP_PACKAGES[k].equals(nav.navPackage())) cur = k;
        }
        showRtl(dialog().setTitle("تطبيق الملاحة").setSingleChoiceItems(items, cur, (d, j) -> {
            String pkg = NavQuery.APP_PACKAGES[j];
            prefs.edit().putString("navApp", pkg).apply();
            d.dismiss();
            if (!nav.installed(pkg)) mapsMissing("", false);
            render();
        }));
    }

    private void logMaps(String s) {
        prefs.edit().putString("mapsLog", new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()) + " " + s).apply();
    }

    private void openMapsDirect(String q, boolean navigate) {
        boolean empty = q == null || q.trim().isEmpty();
        final String pkg = nav.navPackage();
        if (!nav.installed(pkg)) { logMaps(pkg + " not installed/disabled"); mapsMissing(empty ? "" : q, navigate); return; }
        Intent i;
        if (empty) {
            i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        } else if (!NavQuery.MAPS_PACKAGE.equals(pkg)) {
            i = new Intent(Intent.ACTION_VIEW, Uri.parse(NavQuery.appUri(pkg, q, navigate, "")));
            i.setPackage(pkg);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        } else {
            i = new Intent(Intent.ACTION_VIEW, Uri.parse(navigate ? NavQuery.navigationUri(q, prefs.getString("avoid", "")) : NavQuery.searchUri(q)));
            i.setPackage(NavQuery.MAPS_PACKAGE);
        }
        adjacentIfSplit(i);
        final boolean adjacent = (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT) != 0;
        if (tryStartFast(i)) {
            logMaps("started" + (adjacent ? " (adjacent)" : ""));
            if (adjacent) {
                // Some head units silently ignore split-screen launches. If Maps didn't come up,
                // open it full screen instead and stop trying to split on this unit.
                final Intent retry = new Intent(i);
                retry.setFlags(i.getFlags() & ~Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
                h.postDelayed(() -> {
                    if (!isFinishing() && hasWindowFocus() && !(Build.VERSION.SDK_INT >= 24 && isInMultiWindowMode())) {
                        logMaps("split ignored by system -> full screen");
                        prefs.edit().putBoolean("split2", false).apply();
                        if (tryStart(retry)) toast("شاشتك لا تدعم التقسيم التلقائي — فُتحت الخرائط بملء الشاشة");
                        if (isSplitHost()) finish();
                    }
                }, 2500);
            }
            return;
        }
        logMaps("start failed");
        // Retry once without split / animation options before falling back to the browser.
        i.setFlags(i.getFlags() & ~Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
        if (tryStart(i)) { logMaps("started on retry"); return; }
        // Google Maps missing or disabled: official Maps URL in any browser.
        Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse(NavQuery.webUrl(empty ? "" : q, navigate)));
        adjacentIfSplit(web);
        if (tryStart(web)) { toast("Google Maps غير مثبت — تم الفتح في المتصفح"); return; }
        toast("ثبّت Google Maps من متجر التطبيقات أو متصفحاً متوافقاً");
    }

    private void savedPlace(final String key, String label) {
        String v = prefs.getString(key, "");
        if (v.isEmpty()) ask("اضبط عنوان " + label, "", s -> { prefs.edit().putString(key, s).apply(); navigateTo(label, s); });
        else navigateTo(label, v);
    }

    private void voice() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-SA");
        // Prefer on-device recognition when the platform reports it (no audio leaves the car).
        if (Build.VERSION.SDK_INT >= 31 && android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(this))
            i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, "مثال: خذني البيت • ودني الدوام • أقرب بنزين • وين سيارتي");
        try { startActivityForResult(i, REQ_VOICE); }
        catch (ActivityNotFoundException e) {
            // Fall back to Google Maps' own voice search if the system recogniser is missing.
            toast("التعرف الصوتي غير متوفر في هذه الشاشة — استخدم الميكروفون داخل Google Maps");
            openMaps("", false);
        }
    }

    // ------------------------------------------------------------------ boot experience
    /**
     * Short PHANTOM boot screen drawn OVER the already-rendered home screen, so it never
     * delays the UI: the dashboard is live underneath and the overlay fades out (~0.8 s).
     * Skipped in ECO and when disabled.
     */
    private void showSplash() {
        final ViewGroup decor = (ViewGroup) getWindow().getDecorView();
        final LinearLayout sp = u.column();
        sp.setGravity(Gravity.CENTER);
        sp.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{pal.bg1, pal.bg2}));
        sp.setClickable(true);
        if (logo != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(logo);
            sp.addView(iv, new LinearLayout.LayoutParams(u.dp(96), u.dp(96)));
        }
        TextView brand = u.text("PHANTOM", 44, pal.fg);
        brand.setTypeface(PhantomUi.LIGHT);
        brand.setLetterSpacing(0.35f);
        sp.addView(brand);
        TextView sub = u.text(prefs.getString("car", "DRIVE 2030"), 15, pal.accent);
        sub.setLetterSpacing(0.2f);
        sp.addView(sub);
        decor.addView(sp, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        brand.setAlpha(0f);
        brand.animate().alpha(1f).setDuration(250).start();
        sp.animate().alpha(0f).setStartDelay(550).setDuration(300)
                .withEndAction(() -> decor.removeView(sp)).start();
    }

    // ------------------------------------------------------------------ default launcher (official)
    private static final int REQ_ROLE = 18;

    private boolean isDefaultHome() {
        try {
            ResolveInfo r = getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    PackageManager.MATCH_DEFAULT_ONLY);
            return r != null && r.activityInfo != null && getPackageName().equals(r.activityInfo.packageName);
        } catch (Exception e) { return false; }
    }

    private void homeRoleMenu() {
        boolean held = isDefaultHome();
        String[] items = {held ? "PHANTOM هو الواجهة الرئيسية ✓" : "تعيين PHANTOM واجهة رئيسية",
                "الرجوع إلى لانشر المصنع (إعدادات النظام)",
                "شاشة الإقلاع القصيرة: " + (prefs.getBoolean("noSplash", false) ? "متوقفة" : "مفعّلة")};
        showRtl(dialog().setTitle("الواجهة الرئيسية").setItems(items, (d, j) -> {
            if (j == 0 && !held) requestHomeRole();
            else if (j == 1) system(Settings.ACTION_HOME_SETTINGS);
            else if (j == 2) prefs.edit().putBoolean("noSplash", !prefs.getBoolean("noSplash", false)).apply();
        }));
    }

    /** Android 10+: the system RoleManager dialog. Older versions: the system home-app settings. */
    private void requestHomeRole() {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                android.app.role.RoleManager rm = getSystemService(android.app.role.RoleManager.class);
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) {
                    startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), REQ_ROLE);
                    return;
                }
            } catch (Exception ignored) { }
        }
        system(Settings.ACTION_HOME_SETTINGS);
    }

    // ------------------------------------------------------------------ parking memory
    private void parkingMenu() {
        final ParkingSpot ps = ParkingSpot.parse(prefs.getString("parking", ""));
        List<String> items = new ArrayList<>();
        items.add("حفظ موقعي الآن");
        if (ps != null) {
            items.add("الملاحة إلى سيارتي");
            if (perf().liveMap) items.add("عرض السيارة على الخريطة");
            items.add(ps.note.isEmpty() ? "إضافة ملاحظة (الدور، رقم العمود…)" : "تعديل الملاحظة");
            items.add("حذف الموقع المحفوظ");
        }
        items.add("الحفظ التلقائي عند التوقف: " + (prefs.getBoolean("autoPark", false) ? "مفعّل" : "متوقف"));
        String msg = ps == null ? "لا يوجد موقع محفوظ."
                : (ps.auto ? "حُفظ تلقائياً " : "حُفظ ") + ParkingSpot.ago(ps.time, System.currentTimeMillis())
                + (ps.accuracy > 0 ? " • دقة " + Math.round(ps.accuracy) + " م" : "") + (ps.note.isEmpty() ? "" : "\n" + ps.note);
        final String[] arr = items.toArray(new String[0]);
        AlertDialog.Builder b = dialog().setTitle("موقف السيارة").setItems(arr, (d, j) -> {
            String it = arr[j];
            if (it.startsWith("حفظ موقعي")) saveParking(false);
            else if (it.startsWith("الملاحة")) openMaps(ps.query(), true);
            else if (it.startsWith("عرض")) {
                closeSubScreens(); render();
                liveMap.showPoint(ps.lat, ps.lng);
            } else if (it.startsWith("إضافة") || it.startsWith("تعديل"))
                ask("ملاحظة الموقف", ps.note, n -> prefs.edit().putString("parking", ps.withNote(n).toJson()).apply());
            else if (it.startsWith("حذف")) { prefs.edit().remove("parking").apply(); toast("حُذف موقع الوقوف"); }
            else {
                boolean on = !prefs.getBoolean("autoPark", false);
                prefs.edit().putBoolean("autoPark", on).apply();
                toast(on ? "سيُحفظ مكان السيارة تلقائياً بعد 3 دقائق من التوقف إذا كانت الإشارة دقيقة" : "أُوقف الحفظ التلقائي");
            }
        });
        // AlertDialog cannot show both a message and a list, so the status goes in the title.
        b.setTitle("موقف السيارة — " + msg.replace("\n", " • "));
        showRtl(b);
    }

    private void saveParking(boolean auto) {
        if (!auto && blockedWhileMoving()) return;
        if (last == null || SystemClock.elapsedRealtime() - lastFix > STALE_MS || !last.hasAccuracy() || last.getAccuracy() > (auto ? 20 : 50)) {
            if (!auto) toast("انتظر إشارة GPS حديثة بدقة أفضل من 50 م");
            return;
        }
        ParkingSpot ps = new ParkingSpot(last.getLatitude(), last.getLongitude(), System.currentTimeMillis(), "", last.getAccuracy(), auto);
        prefs.edit().putString("parking", ps.toJson()).apply();
        if (auto) return;
        toast("تم حفظ موقف السيارة محلياً");
        ask("ملاحظة اختيارية (الدور، رقم العمود…)", "", n -> prefs.edit().putString("parking", ps.withNote(n).toJson()).apply());
    }

    // ------------------------------------------------------------------ trips
    private void feedSegmenter() {
        TripSegmenter.Trip t = segmenter.update(safety.state() == SafetyManager.State.MOVING && locked(),
                System.currentTimeMillis(), trip.km(), trip.movingMs());
        if (t != null) onTripFinished(t);
    }

    private void onTripFinished(TripSegmenter.Trip t) {
        if (!t.partial && prefs.getBoolean("autoPark", false)) saveParking(true);
        if (!prefs.getBoolean("journalOn", false)) return;
        final JournalStore j = journal();
        io.execute(() -> j.add(t));
    }

    private JournalStore journal() {
        if (journal == null) journal = new JournalStore(this);
        return journal;
    }

    private boolean inSubScreen() { return inFactory || inHub || inDrawer || inJournal || inDiag; }

    private void closeSubScreens() { inFactory = false; inHub = false; inDrawer = false; inJournal = false; inDiag = false; }

    private void openJournal() {
        if (blockedWhileMoving()) return;
        final JournalStore j = journal();
        final long since = System.currentTimeMillis() - 400L * 86_400_000L;
        io.execute(() -> {
            final List<TripSegmenter.Trip> rows = j.since(since, 1000);
            h.post(() -> { journalRows = rows; closeSubScreens(); inJournal = true; animateNext = true; render(); });
        });
    }

    private View buildJournal() {
        LinearLayout root = u.column();
        root.setPadding(u.dp(12), u.dp(4), u.dp(12), u.dp(6));
        LinearLayout bar = u.row();
        TextView t = u.text("سجل الرحلات", 20, pal.fg);
        t.setTypeface(PhantomUi.MEDIUM);
        t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        bar.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(u.button("رجوع", true, () -> { closeSubScreens(); render(); }), new LinearLayout.LayoutParams(u.dp(120), ViewGroup.LayoutParams.WRAP_CONTENT));
        u.add(root, bar);
        LinearLayout body = u.column();
        boolean on = prefs.getBoolean("journalOn", false);
        if (!on) u.add(body, u.text("السجل متوقف. فعّله ليحفظ ملخص كل رحلة على هذه الشاشة فقط (بلا مسارات أو إحداثيات).", 14, pal.muted));
        u.add(body, u.buttonRow(
                u.button(on ? "إيقاف السجل" : "تفعيل السجل", !on, () -> { prefs.edit().putBoolean("journalOn", !prefs.getBoolean("journalOn", false)).apply(); render(); }),
                u.button("تصدير CSV", false, this::exportJournal),
                u.button("حذف الكل", false, () -> showRtl(dialog().setTitle("حذف سجل الرحلات؟").setMessage("لا يمكن التراجع.")
                        .setPositiveButton("حذف", (d, w) -> { final JournalStore j = journal(); io.execute(j::clear); journalRows = new ArrayList<>(); render(); })
                        .setNegativeButton("إلغاء", null)))));
        java.util.TimeZone tz = java.util.TimeZone.getDefault();
        long now = System.currentTimeMillis();
        JournalMath.Totals w = JournalMath.totals(journalRows, JournalMath.weekStart(now, tz));
        JournalMath.Totals m = JournalMath.totals(journalRows, JournalMath.monthStart(now, tz));
        u.add(body, u.buttonRow(totalsTile("هذا الأسبوع", w), totalsTile("هذا الشهر", m)));
        u.add(body, u.section("آخر الرحلات"));
        SimpleDateFormat df = new SimpleDateFormat("EEE d MMM", Locale.forLanguageTag("ar-SA-u-nu-latn"));
        int shown = 0;
        for (TripSegmenter.Trip x : journalRows) {
            if (shown++ >= 40) break;
            String line = df.format(new Date(x.start)) + "  •  " + hm12(clockHours(x.start)) + " – " + hm12(clockHours(x.end))
                    + "  •  " + String.format(Locale.ROOT, "%.1f كم", x.km) + "  •  " + TripComputer.duration(x.movingMs)
                    + (x.partial ? "  •  جزئي" : "");
            TextView r = u.text(line, 14, pal.fg);
            r.setGravity(Gravity.START);
            r.setBackground(u.shape(ThemeSpec.Colors.withAlpha(pal.fg, 0x0C), 0, 12));
            r.setPadding(u.dp(12), u.dp(10), u.dp(12), u.dp(10));
            u.add(body, r);
        }
        if (journalRows.isEmpty()) u.add(body, u.text("لا توجد رحلات مسجلة بعد.", 14, pal.muted));
        u.add(body, u.text("«جزئي»: لم يصل GPS إلى PHANTOM طوال الرحلة (مثلاً أثناء فتح تطبيق ملاحة بملء الشاشة)، فسُجّل الجزء المعروف فقط.", 12, pal.muted));
        ScrollView sc = new ScrollView(this);
        sc.addView(body);
        root.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return root;
    }

    private double clockHours(long wall) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(wall);
        return c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60.0;
    }

    private TextView totalsTile(String label, JournalMath.Totals t) {
        double avg = t.avgKmh();
        TextView v = u.text(label + "\n" + t.trips + " رحلة  •  " + String.format(Locale.ROOT, "%.0f كم", t.km) + "\n"
                + TripComputer.duration(t.movingMs) + "  •  متوسط " + (Double.isNaN(avg) ? "—" : Math.round(avg) + " كم/س"), 14, pal.fg);
        v.setBackground(u.panelBg(pal.panel, 0));
        v.setPadding(u.dp(10), u.dp(12), u.dp(10), u.dp(12));
        return v;
    }

    private static final int REQ_CSV = 16, REQ_REPORT = 17;
    private String pendingExport = "";

    private void exportJournal() {
        pendingExport = JournalMath.csv(journalRows, java.util.TimeZone.getDefault());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "phantom_trips.csv");
        try { startActivityForResult(i, REQ_CSV); }
        catch (ActivityNotFoundException e) { toast("مدير الملفات غير متوفر في هذه الشاشة"); }
    }

    // ------------------------------------------------------------------ diagnostics
    private void installCrashLog() {
        if (crashHandlerInstalled) return;
        crashHandlerInstalled = true;
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        final File f = new File(getFilesDir(), "errors.log");
        Thread.setDefaultUncaughtExceptionHandler((th, ex) -> {
            try {
                StringBuilder b = new StringBuilder();
                b.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date())).append(" ").append(ex).append('\n');
                StackTraceElement[] st = ex.getStackTrace();
                for (int k = 0; k < st.length && k < 12; k++) b.append("  at ").append(st[k]).append('\n');
                String old = f.exists() && f.length() < 40_000 ? readSmallFile(f) : "";
                try (FileOutputStream o = new FileOutputStream(f)) {
                    String all = b + old;
                    o.write(all.substring(0, Math.min(all.length(), 20_000)).getBytes(StandardCharsets.UTF_8));
                }
            } catch (Throwable ignored) { }
            if (prev != null) prev.uncaughtException(th, ex);
        });
    }

    private String errorLog() {
        File f = new File(getFilesDir(), "errors.log");
        if (!f.exists()) return "";
        return readSmallFile(f);
    }

    /** java.nio.file needs API 26; minSdk is 23, so read with plain streams. */
    private static String readSmallFile(File f) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0 && bo.size() < 64_000) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    /** Diagnostic facts; deliberately contains no coordinates, addresses, names or app lists. */
    private List<String[]> diagFacts() {
        List<String[]> l = new ArrayList<>();
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        Configuration cf = getResources().getConfiguration();
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        String ver = "?";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }
        long age = last == null ? -1 : (SystemClock.elapsedRealtime() - lastFix) / 1000;
        l.add(new String[]{"أندرويد", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"});
        l.add(new String[]{"PHANTOM", ver});
        l.add(new String[]{"الشاشة", dm.widthPixels + "×" + dm.heightPixels + " px • " + cf.screenWidthDp + "×" + cf.screenHeightDp + " dp • كثافة " + dm.densityDpi + " dpi"});
        l.add(new String[]{"الذاكرة", String.format(Locale.ROOT, "%.1f GB، المتاح %.1f GB%s", mi.totalMem / 1e9, mi.availMem / 1e9, am != null && am.isLowRamDevice() ? " • قليلة" : "")});
        l.add(new String[]{"ذاكرة PHANTOM (PSS)", String.format(Locale.ROOT, "%.0f MB", android.os.Debug.getPss() / 1024.0)});
        l.add(new String[]{"وضع الأداء", perf().ar});
        l.add(new String[]{"GPS", gpsStateText() + (age >= 0 ? " • آخر قراءة قبل " + age + " ث" : " • لا قراءة بعد")
                + (last != null && last.hasAccuracy() ? " • دقة " + Math.round(last.getAccuracy()) + " م" : "")});
        l.add(new String[]{"قفل القيادة", locked() ? "مفعّل (حركة)" : "غير مفعّل"});
        l.add(new String[]{"الواجهة الرئيسية", isDefaultHome() ? "PHANTOM" : "لانشر آخر (المصنع)"});
        l.add(new String[]{"الخريطة", !perf().liveMap ? "متوقفة (اقتصادي)" : liveMap.failed() ? "تعذر تشغيل المحرك" : mapFailToastShown ? "فشل تحميل (اتصال؟)" : "تعمل"});
        l.add(new String[]{"الإنترنت", netState()});
        l.add(new String[]{"تطبيق الملاحة", nav.shortName() + (nav.installed(nav.navPackage()) ? "" : " — غير مثبت")});
        l.add(new String[]{"إذن الموقع", hasGpsPermission() ? "ممنوح" : "غير ممنوح"});
        l.add(new String[]{"إذن الإشعارات (الوسائط)", media.hasAccess() ? "ممنوح" : "غير ممنوح"});
        l.add(new String[]{"جلسة وسائط", media.available() ? "متصلة (" + media.appName + ")" : "لا توجد"});
        l.add(new String[]{"التعرف الصوتي", voiceStatus()});
        l.add(new String[]{"مدة التشغيل", TripComputer.duration(SystemClock.elapsedRealtime() - appStartedAt)});
        l.add(new String[]{"آخر فتح للخرائط", prefs.getString("mapsLog", "—")});
        return l;
    }

    private void openDiag() { closeSubScreens(); inDiag = true; animateNext = true; render(); }

    private View buildDiag() {
        LinearLayout root = u.column();
        root.setPadding(u.dp(12), u.dp(4), u.dp(12), u.dp(6));
        LinearLayout bar = u.row();
        TextView t = u.text("التشخيص", 20, pal.fg);
        t.setTypeface(PhantomUi.MEDIUM);
        t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        bar.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(u.button("تحديث", false, this::render), new LinearLayout.LayoutParams(u.dp(110), ViewGroup.LayoutParams.WRAP_CONTENT));
        bar.addView(u.button("رجوع", true, () -> { closeSubScreens(); render(); }), new LinearLayout.LayoutParams(u.dp(110), ViewGroup.LayoutParams.WRAP_CONTENT));
        u.add(root, bar);
        LinearLayout body = u.column();
        for (String[] f : diagFacts()) {
            LinearLayout r = u.row();
            TextView k = u.text(f[0], 14, pal.muted);
            k.setGravity(Gravity.START);
            r.addView(k, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView v = u.text(f[1], 14, pal.fg);
            v.setGravity(Gravity.START);
            r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
            u.add(body, r);
        }
        u.add(body, u.section("أدوات الصيانة"));
        List<View> tools = new ArrayList<>();
        tools.add(u.chip("إعادة تهيئة الخريطة", false, () -> { liveMap.onDestroy(); mapFailToastShown = false; render(); toast("أُعيدت تهيئة الخريطة"); }));
        tools.add(u.chip("إعادة فحص الموقع", false, () -> { stopGps(); startGps(); render(); }));
        tools.add(u.chip("مسح ذاكرة الأيقونات", false, () -> { iconCache.evictAll(); toast("مُسحت ذاكرة الأيقونات المؤقتة"); }));
        tools.add(u.chip("إعادة ضبط الثيم", false, () -> showRtl(dialog().setTitle("إعادة ضبط الثيم؟")
                .setPositiveButton("نعم", (d, w) -> apply(ThemeSpec.defaults())).setNegativeButton("إلغاء", null))));
        tools.add(u.chip("تفعيل الوضع الاقتصادي", eco(), () -> setPerf(PerformanceMode.ECO)));
        tools.add(u.chip("تصدير تقرير", false, this::exportReport));
        tools.add(u.chip("مسح سجل الأخطاء", false, () -> { new File(getFilesDir(), "errors.log").delete(); render(); }));
        u.grid(body, tools, landscape() ? 4 : 2);
        u.add(body, u.section("سجل الأخطاء المحلي"));
        String log = errorLog();
        TextView lv = u.text(log.isEmpty() ? "لا توجد أخطاء مسجلة." : log, 11, log.isEmpty() ? pal.muted : pal.fg);
        lv.setGravity(Gravity.START);
        lv.setTextDirection(View.TEXT_DIRECTION_LTR);
        u.add(body, lv);
        ScrollView sc = new ScrollView(this);
        sc.addView(body);
        root.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return root;
    }

    private void exportReport() {
        StringBuilder b = new StringBuilder("PHANTOM DRIVE — تقرير تشخيص (بلا إحداثيات أو بيانات شخصية)\n\n");
        for (String[] f : diagFacts()) b.append(f[0]).append(": ").append(f[1]).append('\n');
        b.append("\nسجل الأخطاء:\n").append(errorLog().isEmpty() ? "لا يوجد" : errorLog());
        pendingExport = b.toString();
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE, "phantom_diagnostics.txt");
        try { startActivityForResult(i, REQ_REPORT); }
        catch (ActivityNotFoundException e) {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) { cm.setPrimaryClip(ClipData.newPlainText("PHANTOM diagnostics", pendingExport)); toast("نُسخ التقرير إلى الحافظة"); }
        }
    }

    private static String coordsOf(Location l) {
        return String.format(Locale.ROOT, "%.6f,%.6f", l.getLatitude(), l.getLongitude());
    }

    private void favoritesMenu() {
        if (blockedWhileMoving()) return;
        final List<Favorites.Item> favs = Favorites.parse(prefs.getString("favs", ""));
        final List<String> items = new ArrayList<>();
        for (Favorites.Item f : favs) items.add("◉ " + f.name);
        items.add("+ إضافة وجهة بعنوان أو إحداثيات");
        items.add("+ إضافة موقعي الحالي");
        final List<SmartNav.Entry> hist = SmartNav.parse(prefs.getString("history", ""));
        final int recentStart = items.size();
        for (int k = 0; k < hist.size() && k < 6; k++) items.add("🕘 " + hist.get(k).name);
        if (!hist.isEmpty()) items.add("✕ مسح سجل الوجهات");
        showRtl(dialog().setTitle("المفضلة (" + favs.size() + "/" + Favorites.MAX + ") والوجهات الأخيرة")
                .setItems(items.toArray(new String[0]), (d, j) -> {
                    if (j >= recentStart) {
                        int r = j - recentStart;
                        if (r < Math.min(6, hist.size())) navigateTo(hist.get(r).name, hist.get(r).query);
                        else { prefs.edit().remove("history").apply(); toast("مُسح سجل الوجهات"); render(); }
                        return;
                    }
                    if (j < favs.size()) {
                        final Favorites.Item f = favs.get(j);
                        showRtl(dialog().setTitle(f.name).setMessage(f.query)
                                .setPositiveButton("انطلق", (a, b) -> navigateTo(f.name, f.query))
                                .setNeutralButton("حذف", (a, b) -> {
                                    favs.remove(f);
                                    prefs.edit().putString("favs", Favorites.write(favs)).apply();
                                    render();
                                })
                                .setNegativeButton("إغلاق", null));
                    } else if (favs.size() >= Favorites.MAX) {
                        toast("الحد الأقصى " + Favorites.MAX + " وجهة — احذف واحدة أولاً");
                    } else if (j == favs.size()) {
                        ask("العنوان أو الإحداثيات (مثال: 24.7136,46.6753)", "", q ->
                                ask("اسم مختصر للوجهة", "", n -> addFav(favs, n, q)));
                    } else {
                        if (last == null || SystemClock.elapsedRealtime() - lastFix > STALE_MS) { toast("لا توجد قراءة GPS حديثة"); return; }
                        final String q = coordsOf(last);
                        ask("اسم مختصر لهذا الموقع", "", n -> addFav(favs, n, q));
                    }
                }));
    }

    private void addFav(List<Favorites.Item> favs, String name, String q) {
        favs.add(new Favorites.Item(name, q));
        prefs.edit().putString("favs", Favorites.write(favs)).apply();
        toast("أُضيفت إلى المفضلة");
        render();
    }

    // ------------------------------------------------------------------ media & apps
    private String musicPackage() {
        ComponentName c = ComponentName.unflattenFromString(prefs.getString("app_music", ""));
        return c == null ? "" : c.getPackageName();
    }

    private void mediaPlayPause() { if (!media.playPause()) mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); }

    private void mediaNext() { if (!media.next()) mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); }

    private void mediaPrevious() { if (!media.previous()) mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); }

    /** Called by MediaHub; updates views in place, re-renders only if the card's layout must change. */
    private void onMediaChanged() {
        if (released || inSubScreen()) return;
        if (media.available() != mediaShownAvailable && (mediaTitle != null || !playTiles.isEmpty())) { render(); return; }
        if (mediaTitle != null) {
            mediaTitle.setText(media.title.isEmpty() ? media.appName : media.title);
            String sub = media.artist.isEmpty() ? media.appName : media.artist + "  •  " + media.appName;
            mediaSub.setText(sub);
            if (media.art != null) mediaArt.setImageBitmap(media.art);
            else mediaArt.setImageDrawable(u.icon(R.drawable.ic_play, pal.muted, 28));
        }
        for (TextView t : playTiles) {
            Drawable d = u.icon(media.playing ? R.drawable.ic_pause : R.drawable.ic_play, pal.onAccent, 28);
            if (d != null) t.setCompoundDrawables(null, d, null, null);
        }
        updateMediaProgress();
        scheduleMediaTick();
    }

    private void updateMediaProgress() {
        if (mediaBar == null) return;
        long pos = media.position();
        mediaBar.setProgress(MediaMath.permille(pos, media.duration));
        mediaTime.setText(media.duration > 0
                ? TripComputer.duration(pos) + " / " + TripComputer.duration(media.duration) : "");
    }

    private final Runnable mediaTick = new Runnable() {
        @Override public void run() {
            updateMediaProgress();
            scheduleMediaTick();
        }
    };

    /** Progress ticks only while something plays and the bar is on screen (ECO: every 5 s). */
    private void scheduleMediaTick() {
        h.removeCallbacks(mediaTick);
        if (media != null && media.playing && mediaBar != null && !released)
            h.postDelayed(mediaTick, eco() ? 5_000 : 1_000);
    }

    private void mediaAccessDialog() {
        showRtl(dialog().setTitle("عرض اسم الأغنية والغلاف")
                .setMessage("ليظهر اسم المقطع والفنان والغلاف والتقدم، يحتاج PHANTOM إذن «الوصول إلى الإشعارات» من أندرويد.\n\n"
                        + "• يُستخدم فقط لقراءة جلسات الوسائط (Spotify وYouTube Music وغيرهما).\n"
                        + "• لا يقرأ PHANTOM نصوص إشعاراتك ولا يخزنها ولا يرسلها لأي جهة.\n"
                        + "• يمكنك سحب الإذن في أي وقت من نفس الصفحة.\n\n"
                        + "في الصفحة التالية فعّل PHANTOM DRIVE ثم ارجع.")
                .setPositiveButton("فتح الإعدادات", (d, w) -> {
                    if (!tryStart(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)))
                        toast("هذه الشاشة لا تتيح صفحة الوصول إلى الإشعارات");
                })
                .setNeutralButton("لا تسألني", (d, w) -> { prefs.edit().putBoolean("mediaAskOff", true).apply(); render(); })
                .setNegativeButton("ليس الآن", null));
    }

    private void cycleClusterStyle() {
        ThemeSpec n = spec.copy();
        n.cluster = (n.cluster + 1) % 3;
        apply(n);
    }

    // ------------------------------------------------------------------ short Arabic voice replies (optional)
    private android.speech.tts.TextToSpeech tts;
    private boolean ttsReady;

    /** Speaks a short confirmation when enabled and an Arabic TTS engine exists. Initialised lazily. */
    private void reply(final String text) {
        if (!prefs.getBoolean("voiceReplies", false)) return;
        if (tts == null) {
            tts = new android.speech.tts.TextToSpeech(this, status -> {
                if (status != android.speech.tts.TextToSpeech.SUCCESS || tts == null) return;
                int r = tts.setLanguage(new Locale("ar"));
                ttsReady = r != android.speech.tts.TextToSpeech.LANG_MISSING_DATA && r != android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED;
                if (ttsReady) tts.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "phantom");
                else toast("لا يوجد محرك نطق عربي في هذه الشاشة");
            });
            return;
        }
        if (ttsReady) tts.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "phantom");
    }

    private String voiceStatus() {
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) return "غير متوفر";
        if (Build.VERSION.SDK_INT >= 31 && android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) return "على الجهاز (دون إنترنت)";
        return "متوفر (قد يحتاج إنترنت)";
    }

    private void mediaKey(int code) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        long t = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
    }

    private void volume(int dir) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI);
    }

    private void phone() {
        String saved = prefs.getString("app_phone", "");
        if (!saved.isEmpty()) { chooseApp("phone", "اختر تطبيق الهاتف أو البلوتوث", false); return; }
        if (locked()) { if (!tryStart(new Intent(Intent.ACTION_DIAL))) toast("لا يوجد تطبيق هاتف"); return; }
        chooseApp("phone", "اختر تطبيق الهاتف أو البلوتوث", false);
    }

    private void launchComponent(ComponentName c) {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(c)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        adjacentIfSplit(i);
        if (!tryStart(i)) toast("تعذر فتح التطبيق");
    }

    /** App list is loaded off the UI thread (icons are never loaded: saves RAM). */
    private void chooseApp(final String key, final String title, boolean force) {
        String saved = prefs.getString("app_" + key, "");
        if (!force && !key.isEmpty() && !saved.isEmpty()) {
            ComponentName c = ComponentName.unflattenFromString(saved);
            if (c != null) { launchComponent(c); return; }
        }
        if (blockedWhileMoving()) return;
        final PackageManager pm = getPackageManager();
        new Thread(() -> {
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            final List<ResolveInfo> apps = pm.queryIntentActivities(q, 0);
            final List<ResolveInfo> keep = new ArrayList<>();
            final List<String> labels = new ArrayList<>();
            for (ResolveInfo r : apps) if (!r.activityInfo.packageName.equals(getPackageName())) keep.add(r);
            final List<String> raw = new ArrayList<>();
            for (ResolveInfo r : keep) raw.add(r.loadLabel(pm).toString());
            Integer[] idx = new Integer[keep.size()];
            for (int k = 0; k < idx.length; k++) idx[k] = k;
            // Plain Comparator: Comparator.comparing() needs API 24, minSdk is 23.
            java.util.Arrays.sort(idx, new Comparator<Integer>() {
                @Override public int compare(Integer a, Integer b) { return String.CASE_INSENSITIVE_ORDER.compare(raw.get(a), raw.get(b)); }
            });
            final List<ResolveInfo> sorted = new ArrayList<>();
            for (Integer k : idx) { sorted.add(keep.get(k)); labels.add(raw.get(k)); }
            h.post(() -> {
                if (isFinishing()) return;
                showRtl(dialog().setTitle(title).setItems(labels.toArray(new String[0]), (d, j) -> {
                    ResolveInfo r = sorted.get(j);
                    ComponentName c = new ComponentName(r.activityInfo.packageName, r.activityInfo.name);
                    if (!key.isEmpty()) prefs.edit().putString("app_" + key, c.flattenToString()).apply();
                    launchComponent(c);
                }).setNegativeButton("إلغاء", null));
            });
        }, "app-list").start();
    }

    private void system(String action) {
        if (!tryStart(new Intent(action))) toast("هذا الخيار غير متوفر في هذه الشاشة");
    }

    // ------------------------------------------------------------------ settings
    private void settings() {
        if (blockedWhileMoving()) return;
        final String[] items = {
                "عنوان المنزل", "عنوان العمل", "اسم السيارة",
                "الوضع النهاري / الليلي", "وضع الأداء: " + perf().ar,
                "الأقمار الصناعية والخرائط دون اتصال",
                "الواجهة الرئيسية وشاشة الإقلاع",
                "إعدادات البلوتوث", "إعدادات الموقع", "إعدادات أندرويد",
                "إعادة اختيار مشغل الموسيقى", "إعادة اختيار تطبيق الهاتف",
                "الخرائط بتقسيم الشاشة: " + (splitEnabled() ? "مفعّل" : "متوقف"),
                "فتح الخريطة المقسومة تلقائياً عند التشغيل: " + (prefs.getBoolean("autoSplit", false) ? "مفعّل" : "متوقف"),
                "مسرّع الخرائط (فحص السرعة وإصلاحها)",
                "تفضيلات المسار (تجنب الرسوم / الطرق السريعة)",
                "تطبيق الملاحة: " + nav.shortName(),
                "نظام الساعة: " + (prefs.getBoolean("clock24", false) ? "24 ساعة" : "12 ساعة"),
                "وضع القيادة المبسّط: " + (prefs.getBoolean("driveMode", false) ? "مفعّل" : "متوقف"),
                "تشغيل الوضع المبسّط تلقائياً أثناء الحركة: " + (prefs.getBoolean("driveModeAuto", false) ? "مفعّل" : "متوقف"),
                "شكل العدادات: " + ClusterView.STYLE_NAMES[spec.cluster],
                "اسم الأغنية والغلاف (إذن الإشعارات): " + (media.hasAccess() ? "مفعّل" : "متوقف"),
                "الاقتراحات الذكية: " + (prefs.getBoolean("smartOff", false) ? "متوقفة" : "مفعّلة"),
                "ردود صوتية قصيرة (التعرف الصوتي: " + voiceStatus() + "): " + (prefs.getBoolean("voiceReplies", false) ? "مفعّلة" : "متوقفة"),
                "سجل الرحلات (" + (prefs.getBoolean("journalOn", false) ? "مفعّل" : "متوقف") + ")",
                "موقف السيارة",
                "التشخيص والصيانة",
                "حول PHANTOM DRIVE"};
        showRtl(dialog().setTitle("الإعدادات • PHANTOM").setItems(items, (d, j) -> {
            switch (j) {
                case 0: case 1: {
                    final String k = j == 0 ? "home" : "work";
                    ask(items[j], prefs.getString(k, ""), s -> prefs.edit().putString(k, s).apply());
                    break;
                }
                case 2: ask(items[j], prefs.getString("car", "PHANTOM DRIVE"), s -> { prefs.edit().putString("car", s.length() > 28 ? s.substring(0, 28) : s).apply(); render(); }); break;
                case 3: dayNightMenu(); break;
                case 4: perfMenu(); break;
                case 5: mapsHelp(); break;
                case 6: homeRoleMenu(); break;
                case 7: system(Settings.ACTION_BLUETOOTH_SETTINGS); break;
                case 8: system(Settings.ACTION_LOCATION_SOURCE_SETTINGS); break;
                case 9: system(Settings.ACTION_SETTINGS); break;
                case 10: chooseApp("music", "مشغل الموسيقى", true); break;
                case 11: chooseApp("phone", "تطبيق الهاتف", true); break;
                case 12:
                    if (Build.VERSION.SDK_INT < 24) { toast("تقسيم الشاشة يحتاج أندرويد 7 أو أحدث"); break; }
                    prefs.edit().putBoolean("split2", !splitEnabled()).apply();
                    toast(splitEnabled() ? "ستُفتح الخرائط بجانب لوحة PHANTOM" : "ستُفتح الخرائط بملء الشاشة");
                    break;
                case 13:
                    prefs.edit().putBoolean("autoSplit", !prefs.getBoolean("autoSplit", false)).apply();
                    if (prefs.getBoolean("autoSplit", false) && !splitEnabled()) prefs.edit().putBoolean("split2", true).apply();
                    toast(prefs.getBoolean("autoSplit", false) ? "عند تشغيل الشاشة: لوحة PHANTOM + Google Maps معاً" : "أُلغي الفتح التلقائي");
                    break;
                case 14: mapsAccelerator(); break;
                case 15: routeOptions(); break;
                case 16: navAppMenu(); break;
                case 17: prefs.edit().putBoolean("clock24", !prefs.getBoolean("clock24", false)).apply(); render(); break;
                case 18: prefs.edit().putBoolean("driveMode", !prefs.getBoolean("driveMode", false)).apply(); animateNext = true; render(); break;
                case 19: prefs.edit().putBoolean("driveModeAuto", !prefs.getBoolean("driveModeAuto", false)).apply(); render(); break;
                case 20: cycleClusterStyle(); break;
                case 21: prefs.edit().putBoolean("mediaAskOff", false).apply(); mediaAccessDialog(); break;
                case 22: prefs.edit().putBoolean("smartOff", !prefs.getBoolean("smartOff", false)).remove("sugDismiss").apply(); render(); break;
                case 23: prefs.edit().putBoolean("voiceReplies", !prefs.getBoolean("voiceReplies", false)).apply(); reply("تم تفعيل الردود الصوتية"); break;
                case 24: openJournal(); break;
                case 25: parkingMenu(); break;
                case 26: openDiag(); break;
                default: about();
            }
        }));
    }

    private void dayNightMenu() {
        int cur = prefs.getInt("daynight", SunTimes.AUTO);
        showRtl(dialog().setTitle("الوضع النهاري / الليلي")
                .setSingleChoiceItems(new String[]{"تلقائي حسب الشروق والغروب", "نهاري دائماً", "ليلي دائماً"}, cur, (d, j) -> {
                    prefs.edit().putInt("daynight", j).apply();
                    d.dismiss();
                    render();
                }));
    }

    private void mapsMissing(final String q, final boolean navigate) {
        final String pkg = nav.navPackage();
        final String name = nav.shortName();
        showRtl(dialog().setTitle(name + " غير متوفر").setMessage(
                "تطبيق " + name + " غير مثبت أو معطّل في هذه الشاشة.\n\nثبّته من المتجر، أو اختر تطبيق ملاحة آخر من الإعدادات، أو افتح الخرائط في المتصفح مؤقتاً.")
                .setPositiveButton("المتجر", (d, w) -> {
                    if (!tryStart(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg))))
                        tryStart(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + pkg)));
                })
                .setNeutralButton("المتصفح", (d, w) -> {
                    if (!tryStart(new Intent(Intent.ACTION_VIEW, Uri.parse(NavQuery.webUrl(q, navigate))))) toast("لا يوجد متصفح");
                })
                .setNegativeButton("إغلاق", null));
    }

    private void routeOptions() {
        if (!NavQuery.MAPS_PACKAGE.equals(nav.navPackage())) {
            showRtl(dialog().setTitle("تفضيلات المسار")
                    .setMessage("تجنّب الرسوم والطرق السريعة والعبّارات يُرسَل فقط إلى Google Maps عبر رابطه الرسمي.\n"
                            + nav.shortName() + " لا يستقبل هذه التفضيلات من التطبيقات الأخرى؛ اضبطها من داخل إعداداته.")
                    .setPositiveButton("حسناً", null));
            return;
        }
        final String[] labels = {"تجنب الطرق ذات الرسوم", "تجنب الطرق السريعة", "تجنب العبّارات"};
        final char[] codes = {'t', 'h', 'f'};
        String cur = prefs.getString("avoid", "");
        final boolean[] on = new boolean[3];
        for (int k = 0; k < 3; k++) on[k] = cur.indexOf(codes[k]) >= 0;
        showRtl(dialog().setTitle("تفضيلات المسار (تُرسل إلى Google Maps)")
                .setMultiChoiceItems(labels, on, (d, k, v) -> on[k] = v)
                .setPositiveButton("حفظ", (d, w) -> {
                    StringBuilder b = new StringBuilder();
                    for (int k = 0; k < 3; k++) if (on[k]) b.append(codes[k]);
                    prefs.edit().putString("avoid", b.toString()).apply();
                })
                .setNegativeButton("إلغاء", null));
    }

    /** Diagnoses why Maps feels slow on this unit and links straight to the official fixes. */
    private void mapsAccelerator() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        double total = mi.totalMem / 1e9, avail = mi.availMem / 1e9;
        String mapsVer;
        try { mapsVer = getPackageManager().getPackageInfo(NavQuery.MAPS_PACKAGE, 0).versionName; }
        catch (Exception e) { mapsVer = null; }
        float anim = 1f;
        try { anim = Settings.Global.getFloat(getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f); } catch (Exception ignored) { }
        StringBuilder m = new StringBuilder();
        m.append(String.format(Locale.ROOT, "الذاكرة: %.1f GB، المتاح الآن %.1f GB", total, avail));
        if (weakDevice()) m.append(" — شاشة محدودة الذاكرة");
        m.append("\nGoogle Maps: ").append(mapsVer == null ? "غير مثبت ✕" : "الإصدار " + mapsVer);
        m.append("\nتقسيم الشاشة: ").append(splitEnabled() ? "مفعّل" : "متوقف");
        m.append("\nآخر محاولة فتح: ").append(prefs.getString("mapsLog", "—"));
        m.append("\nسرعة الحركات في النظام: ").append(anim == 0 ? "إيقاف ✓" : anim <= 0.5f ? anim + "x ✓" : anim + "x (بطيئة)");
        if (last != null) m.append("\nدقة GPS: ").append(Math.round(last.getAccuracy())).append(" م").append(last.getAccuracy() > 25 ? " (ضعيفة — افحص الهوائي)" : " ✓");
        m.append("\n\nنصائح:");
        if (weakDevice() && splitEnabled()) m.append("\n• أوقف تقسيم الشاشة: الذاكرة لا تكفي لتطبيقين معاً.");
        if (anim > 0.5f) m.append("\n• اجعل «مقياس مدة الرسوم المتحركة» 0.5x أو إيقاف من خيارات المطوّرين.");
        if (avail < 0.6) m.append("\n• الذاكرة المتاحة قليلة: أغلق التطبيقات المفتوحة في الخلفية.");
        m.append("\n• داخل Maps: الطبقات ← «افتراضي»، وأطفئ «الزحمة» و«ثلاثي الأبعاد» إن لم تحتجها.");
        m.append("\n• نزّل خريطة مدينتك دون اتصال لتحميل فوري حتى مع إنترنت ضعيف.");
        m.append("\n• امسح «ذاكرة التخزين المؤقت» لـ Maps (وليس البيانات) إذا ثقل مع الوقت.");
        showRtl(dialog().setTitle("مسرّع الخرائط").setMessage(m.toString())
                .setPositiveButton("ذاكرة Maps المؤقتة", (d, w) -> tryStart(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + NavQuery.MAPS_PACKAGE))))
                .setNeutralButton(splitEnabled() ? "إيقاف التقسيم" : "تفعيل التقسيم", (d, w) -> {
                    prefs.edit().putBoolean("split2", !splitEnabled()).apply();
                    render();
                })
                .setNegativeButton("سرعة الحركات", (d, w) -> {
                    if (!tryStart(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)))
                        toast("فعّل خيارات المطوّرين: الإعدادات ← حول الجهاز ← اضغط «رقم الإصدار» 7 مرات");
                }));
    }

    // ------------------------------------------------------------------ map engine controls
    private double mapPitch() {
        PerformanceMode m = perf();
        if (!m.liveMap) return 0;
        return prefs.getBoolean("map3d", m == PerformanceMode.ULTRA) ? 45 : 0;
    }

    private void toggle3d() {
        prefs.edit().putBoolean("map3d", mapPitch() == 0).apply();
        liveMap.setPitch(mapPitch());
        if (liveMap.viewMode() != LiveMap.ViewMode.HEADING) liveMap.setViewMode(LiveMap.ViewMode.HEADING);
        render();
    }

    private void cycleMapView() {
        LiveMap.ViewMode[] v = LiveMap.ViewMode.values();
        LiveMap.ViewMode next = v[(liveMap.viewMode().ordinal() + 1) % v.length];
        liveMap.setViewMode(next);
        prefs.edit().putString("mapView", next.name()).apply();
        toast(next == LiveMap.ViewMode.HEADING ? "الخريطة تدور مع اتجاه السيارة"
                : next == LiveMap.ViewMode.NORTH ? "الشمال دائماً للأعلى" : "عرض علوي حر — اضغط «موقعي» للعودة");
    }

    /** Long-press on the live map: pick a destination (only while stopped). */
    private void pickedOnMap(double lat, double lng) {
        if (blockedWhileMoving()) return;
        final String q = NavQuery.format(lat, lng);
        showRtl(dialog().setTitle("موقع مختار من الخريطة").setMessage(q)
                .setPositiveButton("انطلق", (d, w) -> navigateTo("موقع على الخريطة", q))
                .setNeutralButton("أضف للمفضلة", (d, w) -> {
                    List<Favorites.Item> favs = Favorites.parse(prefs.getString("favs", ""));
                    if (favs.size() >= Favorites.MAX) { toast("المفضلة ممتلئة"); return; }
                    ask("اسم مختصر لهذا الموقع", "", n -> addFav(favs, n, q));
                })
                .setNegativeButton("إلغاء", null));
    }

    /** Navigate to a location link or coordinates copied to the clipboard. */
    private void pasteLocation() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        CharSequence cs = null;
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0)
            cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        final String text = cs == null ? "" : cs.toString().trim();
        if (text.isEmpty()) { toast("انسخ رابط موقع (Google Maps أو Waze أو geo:) أو إحداثيات أولاً"); return; }
        double[] c = NavQuery.coordsFromLink(text);
        if (c != null) { navigateTo("موقع من رابط", NavQuery.format(c[0], c[1])); return; }
        if (NavQuery.isGoogleMapsLink(text) && nav.installed(NavQuery.MAPS_PACKAGE)) {
            // Short links can only be resolved by Google Maps itself (no network calls from PHANTOM).
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(text)).setPackage(NavQuery.MAPS_PACKAGE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (tryStartFast(i)) return;
        }
        toast("لم أجد إحداثيات في النص المنسوخ");
    }

    // ------------------------------------------------------------------ app drawer
    private static final class AppEntry {
        final String label, id; final ComponentName cn; final int category;
        AppEntry(String label, ComponentName cn, int category) { this.label = label; this.cn = cn; this.id = cn.flattenToString(); this.category = category; }
    }

    private List<AppEntry> allApps = new ArrayList<>();
    private final java.util.concurrent.ExecutorService io = java.util.concurrent.Executors.newSingleThreadExecutor();
    /** Bounded icon cache (~4 MB) so a 2 GB head unit never balloons. */
    private final android.util.LruCache<String, Bitmap> iconCache = new android.util.LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final java.util.Set<String> iconLoading = new java.util.HashSet<>();
    private String drawerQuery = "", drawerFilter = "all";
    private boolean drawerShowHidden;
    private android.widget.BaseAdapter drawerAdapter;
    private final List<AppEntry> drawerItems = new ArrayList<>();

    private void openDrawer() { inDrawer = true; animateNext = true; drawerQuery = ""; loadApps(); render(); }

    private void loadApps() {
        final PackageManager pm = getPackageManager();
        io.execute(() -> {
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<AppEntry> out = new ArrayList<>();
            for (ResolveInfo r : pm.queryIntentActivities(q, 0)) {
                if (r.activityInfo.packageName.equals(getPackageName())) continue;
                int cat = Build.VERSION.SDK_INT >= 26 ? r.activityInfo.applicationInfo.category : -1;
                out.add(new AppEntry(r.loadLabel(pm).toString(), new ComponentName(r.activityInfo.packageName, r.activityInfo.name), cat));
            }
            Collections.sort(out, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label));
            h.post(() -> { allApps = out; refreshDrawer(); });
        });
    }

    private List<String> appList(String key, int max) { return AppLists.parse(prefs.getString(key, ""), max); }

    private void refreshDrawer() {
        if (drawerAdapter == null) return;
        List<String> fav = appList("favApps", AppLists.MAX_FAV), recent = appList("recentApps", AppLists.MAX_RECENT),
                hidden = appList("hiddenApps", AppLists.MAX_HIDDEN);
        drawerItems.clear();
        List<AppEntry> pool = new ArrayList<>();
        if ("recent".equals(drawerFilter)) {
            for (String id : recent) for (AppEntry e : allApps) if (e.id.equals(id)) pool.add(e);
        } else {
            for (String id : fav) for (AppEntry e : allApps) if (e.id.equals(id)) pool.add(e);   // favourites first
            if (!"fav".equals(drawerFilter)) for (AppEntry e : allApps) if (!fav.contains(e.id)) pool.add(e);
        }
        for (AppEntry e : pool) {
            if (hidden.contains(e.id) != drawerShowHidden) continue;
            if ("maps".equals(drawerFilter) && e.category != 6) continue;       // ApplicationInfo.CATEGORY_MAPS
            if ("audio".equals(drawerFilter) && e.category != 1) continue;      // ApplicationInfo.CATEGORY_AUDIO
            if (AppLists.matches(e.label, drawerQuery)) drawerItems.add(e);
        }
        drawerAdapter.notifyDataSetChanged();
    }

    private void loadIcon(final AppEntry e) {
        if (iconLoading.contains(e.id)) return;
        iconLoading.add(e.id);
        final PackageManager pm = getPackageManager();
        final int size = u.dp(48);
        io.execute(() -> {
            Bitmap b = null;
            try {
                Drawable d = pm.getActivityIcon(e.cn);
                b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                android.graphics.Canvas c = new android.graphics.Canvas(b);
                d.setBounds(0, 0, size, size);
                d.draw(c);
            } catch (Exception ignored) { }
            final Bitmap res = b;
            h.post(() -> {
                iconLoading.remove(e.id);
                if (res != null) iconCache.put(e.id, res);
                if (drawerAdapter != null) drawerAdapter.notifyDataSetChanged();
            });
        });
    }

    private void launchFromDrawer(AppEntry e) {
        prefs.edit().putString("recentApps", AppLists.write(AppLists.touch(appList("recentApps", AppLists.MAX_RECENT), e.id))).apply();
        launchComponent(e.cn);
    }

    private void appMenu(final AppEntry e) {
        if (blockedWhileMoving()) return;
        final boolean fav = appList("favApps", AppLists.MAX_FAV).contains(e.id);
        final boolean hidden = appList("hiddenApps", AppLists.MAX_HIDDEN).contains(e.id);
        String[] items = {fav ? "إزالة من المفضلة" : "تثبيت في المفضلة", hidden ? "إظهار في القائمة" : "إخفاء من قائمة PHANTOM", "معلومات التطبيق"};
        showRtl(dialog().setTitle(e.label).setItems(items, (d, j) -> {
            if (j == 0) prefs.edit().putString("favApps", AppLists.write(AppLists.toggle(appList("favApps", AppLists.MAX_FAV), e.id, AppLists.MAX_FAV))).apply();
            else if (j == 1) prefs.edit().putString("hiddenApps", AppLists.write(AppLists.toggle(appList("hiddenApps", AppLists.MAX_HIDDEN), e.id, AppLists.MAX_HIDDEN))).apply();
            else tryStart(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + e.cn.getPackageName())));
            refreshDrawer();
        }));
    }

    private View buildDrawer() {
        LinearLayout root = u.column();
        root.setPadding(u.dp(12), u.dp(4), u.dp(12), u.dp(6));
        LinearLayout bar = u.row();
        TextView t = u.text("التطبيقات", 20, pal.fg);
        t.setTypeface(PhantomUi.MEDIUM);
        bar.addView(t);
        final EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setText(drawerQuery);
        search.setTextColor(pal.fg);
        search.setHintTextColor(pal.muted);
        search.setTextDirection(View.TEXT_DIRECTION_ANY_RTL);
        search.setBackground(u.shape(ThemeSpec.Colors.withAlpha(pal.fg, 0x12), 0, 14));
        search.setPadding(u.dp(14), u.dp(8), u.dp(14), u.dp(8));
        boolean lockedNow = locked();
        search.setEnabled(!lockedNow);
        search.setHint(lockedNow ? "البحث متاح أثناء التوقف" : "بحث عن تطبيق");
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence a, int b, int c, int d) { }
            @Override public void onTextChanged(CharSequence a, int b, int c, int d) { }
            @Override public void afterTextChanged(android.text.Editable e) { drawerQuery = e.toString(); refreshDrawer(); }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        sp.setMargins(u.dp(10), 0, u.dp(10), 0);
        bar.addView(search, sp);
        bar.addView(u.button("رجوع", true, () -> { inDrawer = false; animateNext = true; render(); }),
                new LinearLayout.LayoutParams(u.dp(120), ViewGroup.LayoutParams.WRAP_CONTENT));
        u.add(root, bar);

        LinearLayout chips = u.row();
        String[][] filters = Build.VERSION.SDK_INT >= 26
                ? new String[][]{{"all", "الكل"}, {"fav", "المفضلة"}, {"recent", "الأخيرة"}, {"maps", "الملاحة"}, {"audio", "الصوت"}}
                : new String[][]{{"all", "الكل"}, {"fav", "المفضلة"}, {"recent", "الأخيرة"}};
        for (final String[] f : filters) {
            TextView c = u.chip(f[1], f[0].equals(drawerFilter), () -> { drawerFilter = f[0]; render(); });
            chips.addView(c, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        int hiddenCount = appList("hiddenApps", AppLists.MAX_HIDDEN).size();
        if (hiddenCount > 0 || drawerShowHidden)
            chips.addView(u.chip(drawerShowHidden ? "رجوع للقائمة" : "المخفية (" + hiddenCount + ")", drawerShowHidden,
                    () -> { drawerShowHidden = !drawerShowHidden; render(); }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));
        u.add(root, chips);

        android.widget.GridView grid = new android.widget.GridView(this);
        Configuration cf = getResources().getConfiguration();
        grid.setNumColumns(Math.max(3, Math.min(8, Math.round(cf.screenWidthDp / (130f * Math.max(ui, 0.8f))))));
        grid.setVerticalSpacing(u.dp(6));
        grid.setHorizontalSpacing(u.dp(6));
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        final int cellH = u.dp(108);
        drawerAdapter = new android.widget.BaseAdapter() {
            @Override public int getCount() { return drawerItems.size(); }
            @Override public Object getItem(int i) { return drawerItems.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View cv, ViewGroup parent) {
                LinearLayout cell;
                ImageView iv;
                TextView tv;
                if (cv == null) {
                    cell = u.column();
                    cell.setGravity(Gravity.CENTER);
                    cell.setMinimumHeight(cellH);
                    cell.setBackground(u.shape(ThemeSpec.Colors.withAlpha(pal.fg, 0x0C), 0, 16));
                    iv = new ImageView(MainActivity.this);
                    cell.addView(iv, new LinearLayout.LayoutParams(u.dp(48), u.dp(48)));
                    tv = u.text("", 13, pal.fg);
                    tv.setMaxLines(2);
                    tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    cell.addView(tv);
                    cell.setLayoutParams(new android.widget.AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cellH));
                } else {
                    cell = (LinearLayout) cv;
                    iv = (ImageView) cell.getChildAt(0);
                    tv = (TextView) cell.getChildAt(1);
                }
                AppEntry e = drawerItems.get(i);
                tv.setText(e.label);
                Bitmap b = iconCache.get(e.id);
                if (b != null) iv.setImageBitmap(b);
                else { iv.setImageDrawable(u.icon(R.drawable.ic_apps, pal.muted, 40)); loadIcon(e); }
                return cell;
            }
        };
        grid.setAdapter(drawerAdapter);
        grid.setOnItemClickListener((a, v, i, id) -> launchFromDrawer(drawerItems.get(i)));
        grid.setOnItemLongClickListener((a, v, i, id) -> { appMenu(drawerItems.get(i)); return true; });
        root.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        u.add(root, u.text(lockedNow ? "إدارة التطبيقات متاحة أثناء التوقف" : "اضغط مطولاً على تطبيق: تثبيت في المفضلة، إخفاء، معلومات", 12, pal.muted));
        refreshDrawer();
        return root;
    }

    // ------------------------------------------------------------------ navigation hub
    private void openHub() { inHub = true; animateNext = true; render(); }

    private View buildHub() {
        LinearLayout root = u.column();
        root.setPadding(u.dp(12), u.dp(4), u.dp(12), u.dp(6));
        LinearLayout bar = u.row();
        TextView t = u.text("مركز الملاحة", 20, pal.fg);
        t.setTypeface(PhantomUi.MEDIUM);
        t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        bar.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(u.text("عبر " + nav.shortName(), 13, pal.muted));
        TextView back = u.button("رجوع", true, () -> { inHub = false; animateNext = true; render(); });
        bar.addView(back, new LinearLayout.LayoutParams(u.dp(130), ViewGroup.LayoutParams.WRAP_CONTENT));
        u.add(root, bar);

        LinearLayout body = u.column();
        boolean land = landscape();
        int cols = land ? 5 : 3;
        final String[] sug = suggestion();
        List<View> tiles = new ArrayList<>();
        if (sug != null) {
            TextView st = u.tile(R.drawable.ic_star, sug[0], true, () -> navigateTo(sug[0], sug[1]));
            st.setOnLongClickListener(v -> suggestionMenu(sug));
            tiles.add(st);
        }
        tiles.add(u.tile(R.drawable.ic_home, "المنزل", false, () -> savedPlace("home", "المنزل")));
        tiles.add(u.tile(R.drawable.ic_work, "العمل", false, () -> savedPlace("work", "العمل")));
        tiles.add(u.tile(R.drawable.ic_fuel, "أقرب وقود", false, () -> openMaps("محطات وقود", false)));
        tiles.add(u.tile(R.drawable.ic_restaurant, "مطاعم", false, () -> openMaps("مطاعم", false)));
        tiles.add(u.tile(R.drawable.ic_hospital, "مستشفيات", false, () -> openMaps("مستشفى", false)));
        tiles.add(u.tile(R.drawable.ic_pharmacy, "صيدليات", false, () -> openMaps("صيدلية", false)));
        tiles.add(u.tile(R.drawable.ic_parking, "موقفي", false, this::parkingMenu));
        tiles.add(u.tile(R.drawable.ic_search, "بحث", false, () -> ask("الوجهة (عنوان أو إحداثيات)", "", s -> navigateTo(null, s))));
        tiles.add(u.tile(R.drawable.ic_mic, "أمر صوتي", false, this::voice));
        tiles.add(u.tile(R.drawable.ic_link, "لصق رابط موقع", false, this::pasteLocation));
        u.grid(body, tiles, cols);

        List<SmartNav.Entry> hist = SmartNav.parse(prefs.getString("history", ""));
        if (!hist.isEmpty()) {
            u.add(body, u.section("الوجهات الأخيرة"));
            List<View> r = new ArrayList<>();
            for (int k = 0; k < hist.size() && k < (land ? 6 : 4); k++) {
                final SmartNav.Entry e = hist.get(k);
                r.add(u.tile(R.drawable.ic_history, e.name, false, () -> navigateTo(e.name, e.query)));
            }
            u.grid(body, r, land ? 6 : 2);
        }
        List<Favorites.Item> favs = Favorites.parse(prefs.getString("favs", ""));
        u.add(body, u.section("المفضلة"));
        List<View> f = new ArrayList<>();
        for (int k = 0; k < favs.size() && k < 8; k++) {
            final Favorites.Item it = favs.get(k);
            f.add(u.tile(R.drawable.ic_place, it.name, false, () -> navigateTo(it.name, it.query)));
        }
        f.add(u.tile(R.drawable.ic_add, "إدارة", false, this::favoritesMenu));
        u.grid(body, f, land ? 6 : 3);
        u.add(body, u.text(perf().liveMap ? "تلميح: اضغط مطولاً على الخريطة لاختيار وجهة (أثناء التوقف)." : "", 12, pal.muted));

        ScrollView sc = new ScrollView(this);
        sc.addView(body);
        root.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return root;
    }

    private void mapsHelp() {
        showRtl(dialog().setTitle("Google Maps: أقمار صناعية ووضع دون اتصال").setMessage(
                "يعمل PHANTOM على فتح تطبيق Google Maps الرسمي فقط، دون مفاتيح API ودون نسخ الخرائط.\n\n"
                        + "• الأقمار الصناعية: داخل Google Maps اضغط زر الطبقات (Layers) ثم اختر «القمر الصناعي».\n"
                        + "• الخرائط دون اتصال: داخل Google Maps اضغط صورة الحساب ← «الخرائط المتاحة بلا اتصال» ← «اختيار خريطتك» ثم «تنزيل». "
                        + "يتطلب ذلك تسجيل الدخول وتوفر الميزة في منطقتك.\n"
                        + "• تقسيم الشاشة: على أندرويد 12L وأحدث يفتح زر «الخريطة ◧» لوحة PHANTOM وGoogle Maps جنباً إلى جنب تلقائياً. "
                        + "اسحب الفاصل لتغيير الأحجام، واضغط رجوع في اللوحة للخروج. إن لم تقسّم شاشتك تلقائياً فاستخدم «تقسيم الشاشة» من التطبيقات الأخيرة.")
                .setPositiveButton("فتح Google Maps", (d, w) -> openMaps("", false))
                .setNegativeButton("إغلاق", null));
    }

    private void about() {
        String v = "1.0.0";
        try { v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }
        showRtl(dialog().setTitle("PHANTOM DRIVE " + v).setMessage(
                "لانشر سيارات مستقل ومجاني: دون إعلانات أو اشتراكات أو تحليلات أو خدمات مدفوعة.\n"
                        + "لا يعدّل نظام المصنع ولا MCU ولا CANBUS ولا يحتاج روت.\n"
                        + "للرجوع إلى لانشر المصنع: الإعدادات ← الواجهة الرئيسية وشاشة الإقلاع ← الرجوع إلى لانشر المصنع.")
                .setPositiveButton("حسناً", null));
    }

    // ------------------------------------------------------------------ theme factory
    private void openFactory() {
        if (blockedWhileMoving()) return;
        inFactory = true;
        factoryScroll = 0;
        render();
    }

    private void applyKeepScroll(ThemeSpec t) {
        if (factoryScrollView != null) factoryScroll = factoryScrollView.getScrollY();
        apply(t);
    }

    private View buildFactory() {
        LinearLayout root = u.column();
        root.setPadding(u.dp(12), u.dp(6), u.dp(12), u.dp(6));
        boolean land = landscape();
        int cols = land ? 5 : 3;

        LinearLayout bar = u.row();
        TextView t = u.text("مصنع الثيمات • " + spec.name, 21, pal.accent);
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        bar.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView back = u.button("✓ رجوع للرئيسية", true, () -> { inFactory = false; render(); });
        bar.addView(back, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        u.add(root, bar);

        LinearLayout body = u.column();
        // Live preview
        LinearLayout prev = u.row();
        prev.setBackground(u.shape(pal.panel, pal.stroke, spec.radius));
        prev.setPadding(u.dp(10), u.dp(8), u.dp(10), u.dp(8));
        TextView pt = u.text(spec.layout.ar + " • " + (day ? "نهاري" : "ليلي") + (" • " + perf().ar), 16, pal.fg);
        prev.addView(pt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView pb = u.button("زر رئيسي", true, () -> { });
        prev.addView(pb, new LinearLayout.LayoutParams(u.dp(150), ViewGroup.LayoutParams.WRAP_CONTENT));
        u.add(body, prev);

        // Presets
        u.add(body, u.section("الملفات الفاخرة (12)"));
        u.grid(body, presetSwatches(ThemeSpec.luxury()), cols);
        u.add(body, u.section("الثيمات الكلاسيكية (15)"));
        u.grid(body, presetSwatches(ThemeSpec.classic()), cols);
        u.add(body, u.text("كل ملف له نسخة نهارية وليلية مترابطة تُشتق تلقائياً.", 12, pal.muted));

        u.add(body, u.section("شكل العدادات وحجم الخريطة"));
        List<View> cl = new ArrayList<>();
        for (int k = 0; k < 3; k++) {
            final int st = k;
            cl.add(u.chip(ClusterView.STYLE_NAMES[k], spec.cluster == k, () -> { ThemeSpec n = spec.copy(); n.cluster = st; applyKeepScroll(n); }));
        }
        String[] ms = {"خريطة 60%", "خريطة 65%", "خريطة 70%"};
        for (int k = 0; k < 3; k++) {
            final int sz = k;
            cl.add(u.chip(ms[k], spec.mapSize == k, () -> { ThemeSpec n = spec.copy(); n.mapSize = sz; applyKeepScroll(n); }));
        }
        u.grid(body, cl, land ? 6 : 3);

        // Layout
        u.add(body, u.section("التخطيط"));
        List<View> lay = new ArrayList<>();
        for (final ThemeSpec.Layout L : ThemeSpec.Layout.values())
            lay.add(u.chip(L.ar, L == spec.layout, () -> { ThemeSpec n = spec.copy(); n.layout = L; applyKeepScroll(n); }));
        u.grid(body, lay, cols);

        // Accent
        u.add(body, u.section("لون التمييز"));
        int[] accents = {0xFF62D7FF, 0xFF79B9FF, 0xFFE8BD64, 0xFF52F2D0, 0xFFC5A0FF, 0xFF75DC9B, 0xFFFFA681, 0xFFFF6B7A, 0xFFE9B3FF, 0xFFC6D1DD};
        List<View> ac = new ArrayList<>();
        for (final int a : accents)
            ac.add(u.swatch(a, a, a == spec.accent ? pal.fg : 0x00000000, a == spec.accent ? "✓" : "", () -> { ThemeSpec n = spec.copy(); n.accent = a; applyKeepScroll(n); }));
        u.grid(body, ac, cols);
        u.add(body, u.buttonRow(u.chip("لون مخصص HEX", false, () -> hexInput("لون التمييز #RRGGBB", spec.accent, 0))));

        // Background
        u.add(body, u.section("الخلفية المتدرجة (محلية وخفيفة)"));
        int[][] bgs = {{0xFF060B16, 0xFF10263F}, {0xFF221A10, 0xFF4A3520}, {0xFF051416, 0xFF0D3036}, {0xFF140F24, 0xFF2D1F4D},
                {0xFF0B0A08, 0xFF1F1A12}, {0xFF24121A, 0xFF4E2430}, {0xFF16181D, 0xFF2A2E36}, {0xFF0A1C15, 0xFF173B2C}, {0xFF0D1B29, 0xFF1F3D58}, {0xFFE8EDF3, 0xFFCAD7E6}};
        List<View> bv = new ArrayList<>();
        for (final int[] g : bgs) {
            boolean sel = g[0] == spec.bg1 && g[1] == spec.bg2;
            bv.add(u.swatch(g[0], g[1], sel ? pal.accent : 0x33FFFFFF, sel ? "✓" : "", () -> { ThemeSpec n = spec.copy(); n.bg1 = g[0]; n.bg2 = g[1]; applyKeepScroll(n); }));
        }
        u.grid(body, bv, cols);
        u.add(body, u.buttonRow(
                u.chip("اللون 1 HEX", false, () -> hexInput("لون الخلفية الأول", spec.bg1, 1)),
                u.chip("اللون 2 HEX", false, () -> hexInput("لون الخلفية الثاني", spec.bg2, 2)),
                u.chip("اتجاه التدرج " + spec.angle + "°", false, () -> { ThemeSpec n = spec.copy(); n.angle = (n.angle + 45) % 360; applyKeepScroll(n); })));

        // Size & radius
        u.add(body, u.section("حجم البطاقات والزوايا"));
        String[] sizes = {"صغير", "متوسط", "كبير"};
        List<View> sz = new ArrayList<>();
        for (int k = 0; k < 3; k++) { final int s = k; sz.add(u.chip(sizes[k], spec.size == k, () -> { ThemeSpec n = spec.copy(); n.size = s; applyKeepScroll(n); })); }
        int[] radii = {0, 10, 18, 28};
        for (final int r : radii) sz.add(u.chip("زاوية " + r, spec.radius == r, () -> { ThemeSpec n = spec.copy(); n.radius = r; applyKeepScroll(n); }));
        u.grid(body, sz, land ? 7 : 4);

        // Cards order & visibility
        u.add(body, u.section("ترتيب البطاقات وإظهارها"));
        for (int k = 0; k < spec.order.size(); k++) {
            final int idx = k;
            final String id = spec.order.get(k);
            final boolean shown = !spec.hidden.contains(id);
            LinearLayout r = u.row();
            TextView name = u.text((k + 1) + ". " + ThemeSpec.cardName(id), 16, shown ? pal.fg : pal.muted);
            name.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            r.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
            r.addView(u.chip("▲", false, () -> moveCard(idx, -1)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(u.chip("▼", false, () -> moveCard(idx, 1)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(u.chip(shown ? "ظاهر" : "مخفي", shown, () -> {
                ThemeSpec n = spec.copy();
                if (shown) {
                    if (n.visibleCards().size() <= 1) { toast("يجب إبقاء بطاقة واحدة على الأقل"); return; }
                    n.hidden.add(id);
                } else n.hidden.remove(id);
                applyKeepScroll(n);
            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f));
            u.add(body, r);
        }

        // Dock order & visibility
        u.add(body, u.section("الشريط السفلي (حتى " + ThemeSpec.DOCK_MAX + " أزرار)"));
        for (int k = 0; k < spec.dock.size(); k++) {
            final int idx = k;
            final String id = spec.dock.get(k);
            final boolean fixed = ThemeSpec.D_SETTINGS.equals(id);
            final boolean shown = fixed || !spec.dockHidden.contains(id);
            LinearLayout r = u.row();
            TextView name = u.text((k + 1) + ". " + ThemeSpec.dockName(id), 16, shown ? pal.fg : pal.muted);
            name.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            r.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
            r.addView(u.chip("▲", false, () -> moveDock(idx, -1)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(u.chip("▼", false, () -> moveDock(idx, 1)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(u.chip(fixed ? "ثابت" : shown ? "ظاهر" : "مخفي", shown && !fixed, () -> {
                if (fixed) { toast("زر الإعدادات يبقى ظاهراً دائماً"); return; }
                ThemeSpec n = spec.copy();
                if (shown) n.dockHidden.add(id); else n.dockHidden.remove(id);
                applyKeepScroll(n);
            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f));
            u.add(body, r);
        }

        // Logo, performance, day/night
        u.add(body, u.section("شعار السيارة"));
        u.add(body, u.buttonRow(
                u.chip(logo == null ? "رفع شعار (صورة من الجهاز)" : "تغيير الشعار", false, this::pickLogo),
                u.chip("إزالة الشعار", false, () -> { new File(getFilesDir(), "logo.png").delete(); logo = null; applyKeepScroll(spec); })));
        u.add(body, u.text("استخدم شعاراً تملك حق استخدامه. يُصغّر تلقائياً إلى 256 بكسل لتوفير الذاكرة.", 13, pal.muted));

        u.add(body, u.section("الأداء والوضع"));
        int dn = prefs.getInt("daynight", SunTimes.AUTO);
        u.add(body, u.buttonRow(
                u.chip("الأداء: " + perf().ar, perf() != PerformanceMode.BALANCED, this::perfMenu),
                u.chip("تلقائي", dn == SunTimes.AUTO, () -> setDayNight(SunTimes.AUTO)),
                u.chip("نهاري", dn == SunTimes.DAY, () -> setDayNight(SunTimes.DAY)),
                u.chip("ليلي", dn == SunTimes.NIGHT, () -> setDayNight(SunTimes.NIGHT))));

        // Import / export
        u.add(body, u.section("تصدير واستيراد (JSON آمن)"));
        u.add(body, u.buttonRow(
                u.chip("تصدير إلى ملف", false, this::exportFile),
                u.chip("نسخ JSON", false, () -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) { cm.setPrimaryClip(ClipData.newPlainText("PHANTOM theme", spec.toJson())); toast("نُسخ الثيم إلى الحافظة"); }
                })));
        u.add(body, u.buttonRow(
                u.chip("استيراد من ملف", false, this::importFile),
                u.chip("لصق من الحافظة", false, this::importClipboard),
                u.chip("إعادة الضبط", false, () -> applyKeepScroll(ThemeSpec.defaults()))));

        final ScrollView sc = new ScrollView(this);
        sc.addView(body);
        factoryScrollView = sc;
        final int y = factoryScroll;
        sc.post(() -> sc.scrollTo(0, y));
        root.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return root;
    }

    private void setDayNight(int m) {
        prefs.edit().putInt("daynight", m).apply();
        if (factoryScrollView != null) factoryScroll = factoryScrollView.getScrollY();
        render();
    }

    private List<View> presetSwatches(List<ThemeSpec> list) {
        List<View> sw = new ArrayList<>();
        for (final ThemeSpec p : list) {
            boolean sel = p.name.equals(spec.name);
            sw.add(u.swatch(p.bg1, p.bg2, sel ? p.accent : ThemeSpec.Colors.withAlpha(p.accent, 0x66),
                    (sel ? "✓ " : "") + p.name + "\n" + p.layout.ar, () -> {
                        ThemeSpec n = p.copy();
                        n.economy = spec.economy;
                        n.dock = new ArrayList<>(spec.dock);           // the dock is personal: keep it
                        n.dockHidden = new java.util.LinkedHashSet<>(spec.dockHidden);
                        applyKeepScroll(n);
                    }));
        }
        return sw;
    }

    private void moveDock(int idx, int dir) {
        int to = idx + dir;
        if (to < 0 || to >= spec.dock.size()) return;
        ThemeSpec n = spec.copy();
        Collections.swap(n.dock, idx, to);
        applyKeepScroll(n);
    }

    private void moveCard(int idx, int dir) {
        int to = idx + dir;
        if (to < 0 || to >= spec.order.size()) return;
        ThemeSpec n = spec.copy();
        Collections.swap(n.order, idx, to);
        n.name = n.name.endsWith("*") ? n.name : n.name + "*";
        applyKeepScroll(n);
    }

    private void hexInput(String title, int current, final int target) {
        ask(title, ThemeSpec.Colors.hex(current), s -> {
            try {
                int c = ThemeSpec.Colors.parseHex(s.startsWith("#") ? s : "#" + s);
                ThemeSpec n = spec.copy();
                if (target == 0) n.accent = c; else if (target == 1) n.bg1 = c; else n.bg2 = c;
                applyKeepScroll(n);
            } catch (IllegalArgumentException e) { toast("لون غير صالح — استخدم الصيغة #RRGGBB"); }
        });
    }

    private void exportFile() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "phantom_theme.json");
        try { startActivityForResult(i, REQ_EXPORT); }
        catch (ActivityNotFoundException e) { toast("مدير الملفات غير متوفر — استخدم «نسخ JSON»"); }
    }

    private void importFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { startActivityForResult(i, REQ_IMPORT); }
        catch (ActivityNotFoundException e) {
            try { startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_IMPORT); }
            catch (ActivityNotFoundException e2) { toast("مدير الملفات غير متوفر — استخدم «لصق من الحافظة»"); }
        }
    }

    private void importClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip().getItemCount() == 0) { toast("الحافظة فارغة"); return; }
        CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        importJson(cs == null ? "" : cs.toString());
    }

    private void importJson(String json) {
        try {
            ThemeSpec t = ThemeSpec.fromJson(json);
            applyKeepScroll(t);
            toast("تم استيراد الثيم: " + t.name);
        } catch (IllegalArgumentException e) {
            toast("ملف ثيم غير صالح: " + e.getMessage());
        }
    }

    private void pickLogo() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try { startActivityForResult(i, REQ_LOGO); }
        catch (ActivityNotFoundException e) {
            try { startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQ_LOGO); }
            catch (ActivityNotFoundException e2) { toast("لا يوجد معرض صور أو مدير ملفات"); }
        }
    }

    private void loadLogo() {
        File f = new File(getFilesDir(), "logo.png");
        logo = f.exists() ? BitmapFactory.decodeFile(f.getAbsolutePath()) : null;
    }

    /** Decodes with inSampleSize, scales to ≤256px and stores a private PNG copy. */
    private void saveLogo(final Uri uri) {
        new Thread(() -> {
            Bitmap out = null;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (InputStream in = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
                if (o.outWidth <= 0 || o.outHeight <= 0) throw new IllegalArgumentException("not an image");
                int sample = 1;
                while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= 256) sample *= 2;
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sample;
                Bitmap b;
                try (InputStream in = getContentResolver().openInputStream(uri)) { b = BitmapFactory.decodeStream(in, null, o2); }
                if (b == null) throw new IllegalArgumentException("decode failed");
                float s = 256f / Math.max(b.getWidth(), b.getHeight());
                out = s < 1 ? Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * s)), Math.max(1, Math.round(b.getHeight() * s)), true) : b;
                if (out != b) b.recycle();
                try (FileOutputStream fo = new FileOutputStream(new File(getFilesDir(), "logo.png"))) { out.compress(Bitmap.CompressFormat.PNG, 100, fo); }
            } catch (Exception e) {
                out = null;
            }
            final Bitmap result = out;
            h.post(() -> {
                if (result == null) { toast("تعذر قراءة الصورة"); return; }
                logo = result;
                applyKeepScroll(spec);
                toast("تم حفظ الشعار محلياً");
            });
        }, "logo").start();
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_ROLE) {
            toast(isDefaultHome() ? "PHANTOM الآن الواجهة الرئيسية — للرجوع: الإعدادات ← الواجهة الرئيسية" : "بقيت الواجهة الرئيسية كما هي");
            return;
        }
        if (result != RESULT_OK || data == null) return;
        if ((req == REQ_CSV || req == REQ_REPORT) && data.getData() != null) {
            try (OutputStream o = getContentResolver().openOutputStream(data.getData())) {
                if (o == null) throw new java.io.IOException("no stream");
                o.write(pendingExport.getBytes(StandardCharsets.UTF_8));
                toast(req == REQ_CSV ? "تم تصدير سجل الرحلات" : "تم حفظ تقرير التشخيص");
            } catch (Exception e) { toast("تعذر حفظ الملف"); }
            pendingExport = "";
            return;
        }
        if (req == REQ_VOICE) {
            ArrayList<String> a = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (a != null && !a.isEmpty()) handleVoice(a.get(0));
        } else if (req == REQ_LOGO && data.getData() != null) {
            saveLogo(data.getData());
        } else if (req == REQ_EXPORT && data.getData() != null) {
            try (OutputStream o = getContentResolver().openOutputStream(data.getData())) {
                if (o == null) throw new java.io.IOException("no stream");
                o.write(spec.toJson().getBytes(StandardCharsets.UTF_8));
                toast("تم تصدير الثيم");
            } catch (Exception e) { toast("تعذر حفظ الملف"); }
        } else if (req == REQ_IMPORT && data.getData() != null) {
            try (InputStream in = getContentResolver().openInputStream(data.getData())) {
                if (in == null) throw new java.io.IOException("no stream");
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > MiniJson.MAX_CHARS * 4) throw new IllegalArgumentException("الملف كبير جداً");
                }
                importJson(new String(bo.toByteArray(), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) { toast(e.getMessage()); }
            catch (Exception e) { toast("تعذر قراءة الملف"); }
        }
    }

    // ------------------------------------------------------------------ GPS
    private boolean hasGpsPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean providerEnabled() {
        try { return lm != null && lm.isProviderEnabled(LocationManager.GPS_PROVIDER); }
        catch (Exception e) { return false; }
    }

    private String gpsStateText() {
        if (lm == null || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)) return "GPS • غير متوفر في هذه الشاشة";
        if (!hasGpsPermission()) return "GPS • الإذن غير ممنوح";
        if (!providerEnabled()) return "GPS • الموقع متوقف في النظام";
        return "GPS • انتظار الإشارة";
    }

    private void requestGps() {
        if (hasGpsPermission()) { startGps(); return; }
        if (prefs.getBoolean("locAsked", false) && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
            // Permanently denied: the system dialog won't appear again — open app settings.
            toast("فعّل إذن الموقع من إعدادات التطبيق");
            tryStart(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            return;
        }
        prefs.edit().putBoolean("locAsked", true).apply();
        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
    }

    @Override
    public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        super.onRequestPermissionsResult(r, p, g);
        if (r != REQ_LOC) return;
        if (hasGpsPermission()) startGps(); else toast("بدون إذن الموقع ستبقى السرعة «—» ولن تُخترع أي قيمة");
        if (!inFactory) render();
    }

    private void startGps() {
        if (gpsRunning || lm == null || !hasGpsPermission()) { setGpsText(gpsStateText()); return; }
        try {
            if (!providerEnabled()) { setGpsText(gpsStateText()); return; }
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, perf().gpsIntervalMs, 0, this, Looper.getMainLooper());
            gpsRunning = true;
            h.removeCallbacks(staleCheck);
            h.postDelayed(staleCheck, 4_000);
            setGpsText("GPS • انتظار قراءة حديثة");
        } catch (SecurityException | IllegalArgumentException e) {
            setGpsText("GPS • تعذر التشغيل");
        }
    }

    private void stopGps() {
        if (lm != null && gpsRunning) {
            try { lm.removeUpdates(this); } catch (SecurityException ignored) { }
        }
        gpsRunning = false;
        h.removeCallbacks(staleCheck);
    }

    @Override
    public void onLocationChanged(Location l) {
        last = l;
        lastFix = SystemClock.elapsedRealtime();
        safety.onFix(l.hasSpeed(), l.getSpeed(), l.hasAccuracy() ? l.getAccuracy() : 0, lastFix);
        trip.onFix(l.getLatitude(), l.getLongitude(), l.hasSpeed(), l.getSpeed(), l.hasAccuracy() ? l.getAccuracy() : 0, lastFix);
        if (lastFix - tripSavedAt > 30_000) { tripSavedAt = lastFix; prefs.edit().putString("trip", trip.toJson()).apply(); }
        feedSegmenter();
        refreshLockUi();
        // Remember an approximate position (for offline sunrise/sunset) at most every 10 minutes.
        if (lastFix - lastLocSave > 600_000 || !prefs.contains("lat")) {
            lastLocSave = lastFix;
            prefs.edit().putString("lat", String.format(Locale.ROOT, "%.2f", l.getLatitude()))
                    .putString("lng", String.format(Locale.ROOT, "%.2f", l.getLongitude())).apply();
        }
        updateSpeed();
        if (liveMap != null) liveMap.update(l);
    }

    /** Re-render only when the lock state actually changes (no per-fix redraws). */
    private void refreshLockUi() {
        boolean now = locked();
        if (now == lockedShown) return;
        if (now && inFactory) { inFactory = false; toast("أُغلق مصنع الثيمات تلقائياً أثناء الحركة"); }
        animateNext = true;
        render();
    }

    private String tripLine() {
        double avg = trip.avgKmh();
        return String.format(Locale.ROOT, "الرحلة %.1f كم  •  %s  •  متوسط %s", trip.km(),
                TripComputer.duration(trip.movingMs()), Double.isNaN(avg) ? "—" : Math.round(avg) + " كم/س");
    }

    private void updateClusters() {
        if (clusters.isEmpty()) return;
        long age = SystemClock.elapsedRealtime() - lastFix;
        boolean fresh = last != null && age <= STALE_MS;
        float kmh = fresh && last.hasSpeed() ? last.getSpeed() * 3.6f : Float.NaN;
        float brg = fresh && last.hasBearing() && last.hasSpeed() && last.getSpeed() > 1.5f ? last.getBearing() : Float.NaN;
        int q = fresh ? TripComputer.gpsQuality(last.hasAccuracy() ? last.getAccuracy() : 0, age) : 0;
        String line = tripLine();
        for (ClusterView cv : clusters) cv.setData(kmh, brg, q, line);
    }

    private void updateSpeed() {
        updateClusters();
        if (last == null || SystemClock.elapsedRealtime() - lastFix > STALE_MS) return;
        setSpeedText(last.hasSpeed() ? String.valueOf(Math.round(last.getSpeed() * 3.6f)) : "—");
        setGpsText("GPS ● " + Math.round(last.getAccuracy()) + " م");
    }

    private void setSpeedText(String s) { for (TextView v : speedViews) v.setText(s); }

    private void setGpsText(String s) { for (TextView v : gpsViews) v.setText(s); }

    @Override public void onProviderEnabled(String p) { setGpsText("GPS • انتظار قراءة حديثة"); }

    @Override public void onProviderDisabled(String p) { setSpeedText("—"); setGpsText("GPS • الموقع متوقف في النظام"); }

    @Override public void onStatusChanged(String p, int s, Bundle b) { }
}
