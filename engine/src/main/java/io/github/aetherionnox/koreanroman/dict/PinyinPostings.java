package io.github.aetherionnox.koreanroman.dict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import io.github.aetherionnox.koreanroman.core.FuzzyRules;
import java.util.Arrays;
import java.util.List;

/** Cache the same scoped readings and docid order used by the FTS pinyin channel.
 * The index is rebuilt for each immutable dictionary, never for a personal overlay. */
final class PinyinPostings {
    private static final int BUCKETS = 26 + 26*26;
    private final String[] origins;
    private final String[] spellings;
    private final byte[] lengths;
    private final int[][] byId = new int[BUCKETS][], byLength = new int[BUCKETS][];
    private final int[] sizes = new int[BUCKETS];
    // CSR: every origin owns a contiguous range of primary dictionary variants.
    private final int[] begin, ids;
    private long bytes = 65536;

    static PinyinPostings load(SQLiteDatabase db, android.content.Context context, Pinyin data, int budget)
            throws java.io.IOException {
        int kind = DictionaryIndex.Source.HANJA.ordinal();
        String from = " FROM spelling_keys s WHERE s.kind=" + kind
                + " AND EXISTS (SELECT 1 FROM lookup k WHERE k.kind=s.kind AND k.key=s.key AND k.weight=0)";
        int n;
        try (Cursor c = db.rawQuery("SELECT count(*)" + from, null)) {
            if (!c.moveToFirst()) return null;
            n = c.getInt(0);
            if (n <= 0 || n > budget / 100) return null;
        }
        // A separate Pinyin instance keeps the writer off the reader's mutable LRU.
        if (data == null) data = new Pinyin(context);
        int links;
        try (Cursor c = db.rawQuery("SELECT count(*),min(entry),max(entry),min(variant),max(variant)"
                + " FROM lookup WHERE kind=" + kind + " AND weight=0", null)) {
            if (!c.moveToFirst() || c.getLong(0) > budget/8 || c.getLong(1) <= 0
                    || c.getLong(2) > 0x7fffff || c.getLong(3) < 0 || c.getLong(4) > 255) return null;
            links = c.getInt(0);
        }
        PinyinPostings out = new PinyinPostings(n, links);
        try (Cursor c = db.rawQuery("SELECT s.key,length(trim(s.key,char(57344))),k.entry,k.variant"
                + " FROM spelling_keys s CROSS JOIN lookup k ON k.kind=s.kind AND k.key=s.key"
                + " AND k.weight=0 WHERE s.kind=" + kind + " ORDER BY s.id,k.entry,k.variant", null)) {
            int row = 0, link = 0;
            while (c.moveToNext()) {
                String key = c.getString(0);
                if (link >= links) return null;
                out.ids[link++] = (c.getInt(2) << 8) | c.getInt(3);
                if (row > 0 && key.equals(out.origins[row-1])) continue;
                int len = c.getInt(1);
                if (len > 255 || row >= n) return null;
                List<String> readings = data.scopedReadings(key);
                String joined = android.text.TextUtils.join("\n", readings);
                out.begin[row] = link-1;
                out.origins[row] = key;
                out.spellings[row] = joined;
                out.lengths[row] = (byte)len;
                out.bytes += 128L + 2L*(key.length() + joined.length());
                out.add(row++, joined);
                if (out.bytes > budget) return null;
            }
            if (row != n) return null;
            out.begin[row] = link;
        }
        out.order();
        return out;
    }

    int begin(int row) { return begin[row]; }
    int id(int i) { return ids[i]; }

    private PinyinPostings(int n, int links) {
        begin = new int[n+1];
        ids = new int[links];
        bytes += 4L*(n+1+links);
        origins = new String[n];
        spellings = new String[n];
        lengths = new byte[n];
        for (int i = 0; i < BUCKETS; i++) byId[i] = new int[8];
    }

    private void add(int row, String joined) {
        int previous = -1;
        for (int i = 0; i < joined.length(); i++) {
            int c = joined.charAt(i) - 'a';
            if (c < 0 || c >= 26) { previous = -1; continue; }
            append(c, row);
            if (previous != -1) append(26 + previous*26 + c, row);
            previous = c;
        }
    }

    private void append(int bucket, int row) {
        int size = sizes[bucket];
        int[] values = byId[bucket];
        if (size != 0 && values[size-1] == row) return;
        if (size == values.length) byId[bucket] = values = Arrays.copyOf(values, size*2);
        values[size] = row;
        sizes[bucket]++;
        bytes += 12;
    }

    private void order() {
        int[] offsets = new int[257];
        for (int b = 0; b < BUCKETS; b++) {
            Arrays.fill(offsets, 0);
            int[] src = byId[b] = Arrays.copyOf(byId[b], sizes[b]);
            int[] dst = byLength[b] = new int[src.length];
            for (int id : src) offsets[length(id) + 1]++;
            for (int j = 1; j < offsets.length; j++) offsets[j] += offsets[j-1];
            for (int id : src) dst[offsets[length(id)]++] = id;
        }
    }

    // A valid match contains every adjacent pair. Walk the smallest list and
    // verify the whole spelling, including the boundaries of polyphonic forms.
    int[] rows(String text, boolean ordered) {
        int best = text.charAt(0)-'a';
        for (int i = 1; i < text.length(); i++) {
            int b = 26 + (text.charAt(i-1)-'a')*26 + text.charAt(i)-'a';
            if (sizes[b] < sizes[best]) best = b;
        }
        return (ordered ? byLength : byId)[best];
    }

    // The same probe can recur under different raw spellings and fuzzy
    // settings. Each page follows the exact row order of its own bucket.
    // One byte per visited row: low nibble stores position+1, high nibble
    // stores the independent exact-reading eligibility check. Zero is cold.
    private record Probe(FuzzyRules.Needle needle, boolean exactOnly) {}
    private final java.util.LinkedHashMap<Probe, byte[]> pages =
            new java.util.LinkedHashMap<>(128, .75f, true);
    private int retained;

    byte[] page(FuzzyRules.Needle needle, boolean exactOnly, int size) {
        if (size < 32 || size > 131072 || Runtime.getRuntime().maxMemory() < (320L << 20)) return null;
        Probe key = new Probe(needle, exactOnly);
        byte[] page = pages.get(key);
        if (page != null) return page;
        page = new byte[size];
        pages.put(key, page);
        retained += size;
        while (retained > (2 << 20) || pages.size() > 512) {
            var oldest = pages.entrySet().iterator();
            retained -= oldest.next().getValue().length;
            oldest.remove();
        }
        return page;
    }

    int position(int row, FuzzyRules.Needle needle, boolean exactOnly) {
        String value = spellings[row], text = needle.text();
        int best = 4;
        for (int start = 0; start < value.length();) {
            int index = value.indexOf(text, start);
            if (index < 0) break;
            int end = value.indexOf('\n', index);
            if (end < 0) end = value.length();
            boolean initial = index == 0 || value.charAt(index-1) == '\n';
            if (initial && index+text.length() == end && !needle.unfinished()) return 0;
            if (!exactOnly && (initial || !needle.unfinished())) {
                int position = initial ? 1 : (index+text.length() == end ? 3 : 2);
                best = Math.min(best, position);
            }
            start = end+1;
        }
        return best;
    }

    int length(int row) { return lengths[row] & 255; }
    String key(int row) { return origins[row]; }
    long estimatedBytes() { return bytes; }
}
