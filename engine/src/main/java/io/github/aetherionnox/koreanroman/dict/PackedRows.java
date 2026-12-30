package io.github.aetherionnox.koreanroman.dict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import io.github.aetherionnox.koreanroman.core.BuiltinPredicates;
import io.github.aetherionnox.koreanroman.core.Candidate;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/** Immutable rows for direct lookup by entry and variant. Keep strings and JSON
 * encoded until needed. A page never splits a row across two byte arrays. */
final class PackedRows {
    private static final int SHIFT = 16, PAGE = 1 << SHIFT;
    private final byte[][] pages;
    private final int[] first, offsets;
    private final byte[] lengths;

    private PackedRows(int max, int count, int pagesAvailable) {
        pages = new byte[pagesAvailable][];
        first = new int[max + 1];
        offsets = new int[count];
        lengths = new byte[count];
    }

    static PackedRows load(SQLiteDatabase db, int budget) {
        if (budget < 2 * PAGE) return null;
        try (Cursor c = db.rawQuery("PRAGMA encoding", null)) {
            if (!c.moveToFirst() || !"UTF-8".equalsIgnoreCase(c.getString(0))) return null;
        }
        PackedRows result;
        try (Cursor c = db.rawQuery("SELECT max(entry),count(*) FROM variants", null)) {
            if (!c.moveToFirst()) return null;
            long max = c.getLong(0), count = c.getLong(1);
            if (max <= 0 || max > 0x7fffff || count <= 0 || count > budget / 5) return null;
            long bytes = budget - 4*(max+1) - 5*count - PAGE;
            if (bytes < PAGE) return null;
            result = new PackedRows((int)max, (int)count, (int)(bytes/(PAGE + 32)));
        }
        String fields = "w.word||char(0)||w.pos||char(0)||w.homonym||char(0)||w.target||char(0)"
                + "||w.language||char(0)||w.definition||char(0)||w.native_status||char(0)"
                + "||v.segments||char(0)||w.forms||char(0)";
        int page = -1, used = PAGE, row = 0, last = 0;
        try (Cursor c = db.rawQuery("SELECT v.entry,v.variant,CAST(" + fields + " AS BLOB)"
                + " FROM variants v CROSS JOIN words w ON w.id=v.entry ORDER BY v.entry,v.variant", null)) {
            while (c.moveToNext()) {
                int entry = c.getInt(0);
                if (entry <= 0 || row >= result.offsets.length) return null;
                if (entry != last) result.first[last = entry] = row;
                int variant = row - result.first[entry];
                if (variant > 255 || c.getLong(1) != variant) return null;
                byte[] data = c.getBlob(2);
                if (data == null || data.length > PAGE) return null;
                int fieldsSeen = 0, end = 0;
                for (int i = 0; i < data.length; i++) {
                    if (data[i] == 0 && ++fieldsSeen == 1) end = i;
                }
                if (fieldsSeen != 9) return null;
                int length = DictionaryIndex.syllables(new String(data, 0, end, StandardCharsets.UTF_8));
                if (length > 255) return null;
                if (used + data.length > PAGE) {
                    if (++page >= result.pages.length) return null;
                    result.pages[page] = new byte[PAGE];
                    used = 0;
                }
                result.lengths[row] = (byte)length;
                result.offsets[row++] = (page << SHIFT) | used;
                System.arraycopy(data, 0, result.pages[page], used, data.length);
                used += data.length;
            }
        }
        return row == result.offsets.length ? result : null;
    }

    int bytes() {
        int count = 0;
        while (count < pages.length && pages[count] != null) count++;
        return count*(PAGE+32) + 4*(first.length+offsets.length) + lengths.length + PAGE;
    }

    private int row(int id) { return first[id >>> 8] + (id & 255); }
    int length(int id) { return lengths[row(id)] & 255; }

    // Two candidates per set. A hit just checks the id, avoiding boxed
    // keys and LRU map nodes. The store serializes accesses to this cache.
    private final Candidate[] hot = new Candidate[Runtime.getRuntime().maxMemory() >= (384L << 20)
            ? 16384 : 4096];

    Candidate candidate(int id) {
        int slot = ((id * 0x9e3779b9) >>> 16) & (hot.length-2);
        Candidate item = hot[slot];
        if (same(item, id)) return item;
        Candidate other = hot[slot+1];
        hot[slot+1] = item;
        return hot[slot] = same(other, id) ? other : decode(id);
    }

    private static boolean same(Candidate item, int id) {
        return item != null && item.entryId() == (id >>> 8) && item.variant() == (id & 255);
    }

    private Candidate decode(int id) {
        int offset = offsets[row(id)];
        byte[] page = pages[offset >>> SHIFT];
        int start = offset & (PAGE-1);
        String[] f = new String[9];
        for (int i = 0; i < f.length; i++) {
            int end = start;
            while (page[end] != 0) end++;
            f[i] = end == start ? "" : new String(page, start, end-start, StandardCharsets.UTF_8);
            start = end + 1;
        }
        return new Candidate(id >>> 8, id & 255, f[0], f[1], f[2], f[3], f[4], f[5], f[6],
                DictionaryIndex.decodeSegments(f[7]), BuiltinPredicates.find(f[0]) == null
                ? Collections.emptyList() : DictionaryIndex.decodeForms(f[8]));
    }
}
