package io.github.aetherionnox.koreanroman.dict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import io.github.aetherionnox.koreanroman.core.FuzzyRules;

/** Negative filter for speculative pinyin queries. Collisions cost an extra
 * SQL lookup. Hits still go through the original spelling and origin checks. */
final class PinyinFilter {
    private static final int PREFIX = 0, INTERNAL = 1, DIRECT = 2;
    private static final int BYTES = 256 * 1024;
    private final byte[][] bits = new byte[3][BYTES];

    static PinyinFilter loadOrBuild(SQLiteDatabase db, android.content.Context context, Pinyin data) throws java.io.IOException {
        PinyinFilter filter = new PinyinFilter();
        db.execSQL("CREATE TABLE IF NOT EXISTS pinyin_filter_v1 (part INTEGER PRIMARY KEY, bits BLOB NOT NULL)");
        try (Cursor saved = db.rawQuery("SELECT part,bits FROM pinyin_filter_v1 ORDER BY part", null)) {
            int part = 0;
            while (saved.moveToNext()) {
                byte[] blob = saved.getBlob(1);
                if (part >= 3 || saved.getInt(0) != part || blob.length != BYTES) return null;
                filter.bits[part++] = blob;
            }
            if (part != 0) return part == 3 ? filter : null;
        }
        if (data == null) data = new Pinyin(context);
        int hanja = DictionaryIndex.Source.HANJA.ordinal();
        int direct = DictionaryIndex.Source.PINYIN.ordinal();
        try (Cursor keys = db.rawQuery("SELECT kind,key FROM spelling_keys WHERE kind=" + direct
                + " OR kind=" + hanja, null)) {
            while (keys.moveToNext()) {
                String key = keys.getString(1);
                if (keys.getInt(0) == direct) filter.add(key, true);
                else for (String reading : data.scopedReadings(key)) filter.add(reading, false);
            }
        }
        try (SQLiteStatement insert = db.compileStatement("INSERT INTO pinyin_filter_v1 VALUES (?,?)")) {
            for (int part = 0; part < 3; part++) {
                insert.bindLong(1, part);
                insert.bindBlob(2, filter.bits[part]);
                insert.execute();
            }
        }
        return filter;
    }

    private static int hash(String value, int start, int size) {
        int h = 1;
        for (int i = start; i < start + size; i++) h = 31 * h + value.charAt(i);
        h *= 0x9e3779b9;
        return (h ^ (h >>> 16)) & (BYTES * 8 - 1);
    }

    void add(String text, boolean direct) {
        if (!direct) {
            for (int size = 2; size <= Math.min(8, text.length()); size++)
                set(PREFIX, hash(text, 0, size));
        }
        for (int start = 0; start < text.length(); start++) {
            for (int size = direct ? 2 : 4; size <= 5 && start + size <= text.length(); size++)
                set(direct ? DIRECT : INTERNAL, hash(text, start, size));
        }
    }

    private void set(int part, int bit) { bits[part][bit >>> 3] |= (byte) (1 << (bit & 7)); }
    private boolean has(int part, int bit) {
        return (bits[part][bit >>> 3] & (1 << (bit & 7))) != 0;
    }

    boolean possible(FuzzyRules.Needle needle, boolean direct) {
        String text = needle.text();
        if (text.length() < (direct || needle.unfinished() ? 2 : 4)) return true;
        if (!direct && needle.unfinished()) return has(PREFIX, hash(text, 0, Math.min(8, text.length())));
        int size = Math.min(5, text.length());
        for (int start = 0; start + size <= text.length(); start++)
            if (!has(direct ? DIRECT : INTERNAL, hash(text, start, size))) return false;
        return true;
    }
}
