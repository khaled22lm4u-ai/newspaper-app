package sa.phantom.drive;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Local-only trip journal (SQLite). Stores trip summaries — never routes or coordinates.
 * All calls are cheap single-row operations; reads are capped.
 */
final class JournalStore extends SQLiteOpenHelper {
    private static final int VERSION = 1, MAX_ROWS = 2000;

    JournalStore(Context c) { super(c.getApplicationContext(), "journal.db", null, VERSION); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE trips (id INTEGER PRIMARY KEY AUTOINCREMENT, start INTEGER NOT NULL, "
                + "end_ts INTEGER NOT NULL, km REAL NOT NULL, moving_ms INTEGER NOT NULL, partial INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX trips_start ON trips(start)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldV, int newV) { /* first schema */ }

    void add(TripSegmenter.Trip t) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues v = new ContentValues();
            v.put("start", t.start); v.put("end_ts", t.end); v.put("km", t.km);
            v.put("moving_ms", t.movingMs); v.put("partial", t.partial ? 1 : 0);
            db.insert("trips", null, v);
            // Keep the journal bounded.
            db.execSQL("DELETE FROM trips WHERE id NOT IN (SELECT id FROM trips ORDER BY start DESC LIMIT " + MAX_ROWS + ")");
        } catch (Exception ignored) { }
    }

    /** Most recent first, trips started at or after {@code since}. */
    List<TripSegmenter.Trip> since(long since, int limit) {
        List<TripSegmenter.Trip> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("trips", new String[]{"start", "end_ts", "km", "moving_ms", "partial"},
                "start >= ?", new String[]{String.valueOf(since)}, null, null, "start DESC", String.valueOf(limit))) {
            while (c.moveToNext())
                out.add(new TripSegmenter.Trip(c.getLong(0), c.getLong(1), c.getDouble(2), c.getLong(3), c.getInt(4) == 1));
        } catch (Exception ignored) { }
        return out;
    }

    void clear() {
        try { getWritableDatabase().delete("trips", null, null); } catch (Exception ignored) { }
    }
}
