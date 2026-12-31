package app.danfeed;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** Key/value storage: taste profile, seen posts, cached avatars, settings. */
public final class Store extends SQLiteOpenHelper {
    public Store(Context context, String database) { super(context, database, null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {}

    public String get(String key) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT v FROM kv WHERE k = ?", new String[] {key})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    public void set(String key, String value) {
        ContentValues row = new ContentValues();
        row.put("k", key);
        row.put("v", value);
        getWritableDatabase().insertWithOnConflict("kv", null, row, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** All of them or none, and much faster than one by one. */
    public void setAll(java.util.Map<String, String> values) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (java.util.Map.Entry<String, String> e : values.entrySet()) set(e.getKey(), e.getValue());
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    public void delete(String key) { getWritableDatabase().delete("kv", "k = ?", new String[] {key}); }
}
