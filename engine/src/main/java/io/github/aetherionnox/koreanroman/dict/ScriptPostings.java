package io.github.aetherionnox.koreanroman.dict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.CancellationSignal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

import static io.github.aetherionnox.koreanroman.dict.DictionaryIndex.Source.*;

/** Sorted UTF-8 keys in SQLite BINARY order. Covers direct short Hangul and
 * Hanja searches, including the four scope variants of a Japanese reading. */
final class ScriptPostings {
    private final byte[] text;
    private final int[] offsets, ids;
    private final int split;

    static ScriptPostings load(SQLiteDatabase db, int budget) {
        String from = " FROM lookup WHERE kind BETWEEN " + HANJA.ordinal() + " AND " + HANGUL.ordinal();
        try (Cursor c = db.rawQuery("SELECT count(*),sum(length(CAST(key AS BLOB))),min(entry),max(entry),"
                + "min(variant),max(variant)" + from, null)) {
            if (!c.moveToFirst() || c.getLong(0) <= 0 || c.getLong(0)*8 + c.getLong(1) + 65536 > budget
                    || c.getLong(2) <= 0 || c.getLong(3) > 0x7fffff || c.getLong(4) < 0 || c.getLong(5) > 255)
                return null;
            return new ScriptPostings(db, from, c.getInt(0), c.getInt(1));
        }
    }

    private ScriptPostings(SQLiteDatabase db, String from, int count, int bytes) {
        ids = new int[count];
        offsets = new int[count+1];
        text = new byte[bytes];
        int row = 0, pos = 0, boundary = 0;
        try (Cursor c = db.rawQuery("SELECT kind,CAST(key AS BLOB),entry,variant" + from
                + " ORDER BY kind,key,weight,entry,variant", null)) {
            while (c.moveToNext()) {
                if (c.getInt(0) == HANJA.ordinal()) boundary++;
                byte[] key = c.getBlob(1);
                System.arraycopy(key, 0, text, pos, key.length);
                pos += key.length;
                ids[row] = (c.getInt(2) << 8) | c.getInt(3);
                offsets[++row] = pos;
            }
        }
        split = boundary;
    }

    private int compare(int row, byte[] key) {
        int start = offsets[row], size = offsets[row+1]-start;
        for (int j = 0; j < size && j < key.length; j++) {
            int d = (text[start+j] & 255) - (key[j] & 255);
            if (d != 0) return d;
        }
        return size < key.length ? -1 : 0;
    }

    private boolean collect(Hits out, String key, int source, int quality, boolean exact,
                            boolean shortOnly, PackedRows packed, CancellationSignal signal) {
        if (signal != null) signal.throwIfCanceled();
        byte[] needle = key.getBytes(StandardCharsets.UTF_8);
        int low = source == HANGUL.ordinal() ? split : 0;
        int end = source == HANGUL.ordinal() ? ids.length : split, high = end;
        while (low < high) {
            int mid = (low+high) >>> 1;
            if (compare(mid, needle) < 0) low = mid+1;
            else high = mid;
        }
        for (int i = low; i < end && compare(i, needle) == 0; i++) {
            if ((i & 255) == 0 && signal != null) signal.throwIfCanceled();
            boolean longer = offsets[i+1]-offsets[i] > needle.length;
            if (longer && exact) break;
            if (longer && shortOnly && packed.length(ids[i]) > 1) continue;
            if (!out.add(ids[i], source, longer ? 1 : quality)) return false;
        }
        return true;
    }

    long[] direct(DictionaryIndex.Key key, boolean exact, boolean shortOnly, PackedRows packed,
                  CancellationSignal signal) {
        if (key.source() != HANJA && key.source() != HANGUL || !exact && key.text().length() >= 3) return null;
        Hits hits = new Hits();
        return collect(hits, key.text(), key.source().ordinal(), 0, exact, shortOnly, packed, signal)
                ? hits.sorted() : null;
    }

    long[] japanese(Map<String, Integer> readings, boolean exact, CancellationSignal signal) {
        Hits hits = new Hits();
        for (Map.Entry<String, Integer> entry : readings.entrySet()) {
            String key = entry.getKey();
            int q = entry.getValue();
            if (key.indexOf('\ue000') >= 0 || q < 0 || q > 255) return null;
            for (int pos = 0; pos < (exact ? 1 : 4); pos++) {
                String scoped = pos == 0 ? key : pos == 1 ? key+"\ue000"
                        : pos == 2 ? "\ue000"+key+"\ue000" : "\ue000"+key;
                if (!collect(hits, scoped, JAPANESE.ordinal(), Math.max(q, (q & ~3)+pos),
                        true, false, null, signal)) return null;
            }
        }
        return hits.sorted();
    }

    // Sorting by id, channel and then quality gives the SQL MIN per group.
    static final class Hits {
        private long[] values = new long[64];
        private int size;

        boolean add(int id, int channel, int quality) {
            if (size == 65536) return false;
            if (size == values.length) values = Arrays.copyOf(values, size*2);
            values[size++] = ((long)id << 11) | (channel << 8) | quality;
            return true;
        }

        long[] sorted() {
            Arrays.sort(values, 0, size);
            int unique = 0;
            for (int i = 0; i < size; i++)
                if (i == 0 || (values[i] >>> 8) != (values[i-1] >>> 8)) values[unique++] = values[i];
            return Arrays.copyOf(values, unique);
        }
    }
}
