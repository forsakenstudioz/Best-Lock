package dev.bestlock.notivault;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** On-device SQLite store for saved notifications. */
public final class VaultDb extends SQLiteOpenHelper {

    public static final class Entry {
        public long id, time;
        public String pkg, app, title, text, sub;
    }

    public static final class AppCount {
        public String pkg, app;
        public int count;
    }

    /** Called (on the listener's thread) whenever something is saved or deleted. */
    public static volatile Runnable onChange;

    private static VaultDb instance;

    public static synchronized VaultDb get(Context c) {
        if (instance == null) instance = new VaultDb(c.getApplicationContext());
        return instance;
    }

    private VaultDb(Context c) {
        super(c, "vault.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE entries (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "pkg TEXT NOT NULL, app TEXT, title TEXT, text TEXT, sub TEXT," +
                "time INTEGER NOT NULL, ukey TEXT UNIQUE)");
        db.execSQL("CREATE INDEX idx_time ON entries(time)");
        db.execSQL("CREATE INDEX idx_pkg ON entries(pkg)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) { }

    /** Returns true if it was new (not a duplicate). */
    public boolean insert(Entry e, String ukey) {
        ContentValues v = new ContentValues();
        v.put("pkg", e.pkg);
        v.put("app", e.app);
        v.put("title", e.title);
        v.put("text", e.text);
        v.put("sub", e.sub);
        v.put("time", e.time);
        v.put("ukey", ukey);
        long id = getWritableDatabase().insertWithOnConflict("entries", null, v,
                SQLiteDatabase.CONFLICT_IGNORE);
        return id != -1;
    }

    /** Newest first. pkg may be null (all apps); search may be empty. */
    public List<Entry> query(String pkg, String search, int limit) {
        StringBuilder where = new StringBuilder("1=1");
        List<String> args = new ArrayList<>();
        if (pkg != null) { where.append(" AND pkg=?"); args.add(pkg); }
        if (search != null && !search.trim().isEmpty()) {
            where.append(" AND (title LIKE ? OR text LIKE ? OR sub LIKE ? OR app LIKE ?)");
            String q = "%" + search.trim() + "%";
            for (int i = 0; i < 4; i++) args.add(q);
        }
        List<Entry> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("entries",
                new String[]{"id", "pkg", "app", "title", "text", "sub", "time"},
                where.toString(), args.toArray(new String[0]), null, null,
                "time DESC, id DESC", String.valueOf(limit))) {
            while (c.moveToNext()) {
                Entry e = new Entry();
                e.id = c.getLong(0);
                e.pkg = c.getString(1);
                e.app = c.getString(2);
                e.title = c.getString(3);
                e.text = c.getString(4);
                e.sub = c.getString(5);
                e.time = c.getLong(6);
                out.add(e);
            }
        }
        return out;
    }

    /** Apps that have saved entries, most entries first. */
    public List<AppCount> apps() {
        List<AppCount> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT pkg, MAX(app), COUNT(*) n FROM entries GROUP BY pkg ORDER BY n DESC", null)) {
            while (c.moveToNext()) {
                AppCount a = new AppCount();
                a.pkg = c.getString(0);
                a.app = c.getString(1);
                a.count = c.getInt(2);
                out.add(a);
            }
        }
        return out;
    }

    public int count() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM entries", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public void delete(long id) {
        getWritableDatabase().delete("entries", "id=?", new String[]{String.valueOf(id)});
        changed();
    }

    public void deleteApp(String pkg) {
        getWritableDatabase().delete("entries", "pkg=?", new String[]{pkg});
        changed();
    }

    public void deleteAll() {
        getWritableDatabase().delete("entries", null, null);
        changed();
    }

    public void deleteOlderThan(long time) {
        getWritableDatabase().delete("entries", "time<?", new String[]{String.valueOf(time)});
    }

    public static void changed() {
        Runnable r = onChange;
        if (r != null) r.run();
    }
}
