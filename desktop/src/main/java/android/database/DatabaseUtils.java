package android.database;

import android.database.sqlite.SQLiteDatabase;

public final class DatabaseUtils {
    private DatabaseUtils() {}
    public static long longForQuery(SQLiteDatabase db, String sql, String[] arguments) {
        try (Cursor cursor = db.rawQuery(sql, arguments)) {
            if (!cursor.moveToFirst()) throw new IllegalStateException("Empty query result");
            return cursor.getLong(0);
        }
    }
}
