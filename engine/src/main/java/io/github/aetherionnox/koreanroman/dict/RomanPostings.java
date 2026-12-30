package io.github.aetherionnox.koreanroman.dict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.CancellationSignal;

import io.github.aetherionnox.koreanroman.core.FuzzyRules;
import java.util.Arrays;
import java.util.List;

/**
 * Immutable auxiliary index for the Latin channels of a completed main dictionary.
 * The mutable personal dictionary and unsupported probes use the original SQL.
 * Store numeric postings, not a separate Java String and Word per alias.
 */
final class RomanPostings {
    private static final int LETTERS = 26, PAIRS = 26 * 26, TRIPLES = PAIRS * 26;
    private static final int STRIDE = LETTERS + PAIRS + TRIPLES;
    private final byte[] text, lengths;
    private final int[] offsets, ids, start, postings;
    private final int[] loanStart = new int[PAIRS+1];
    private final int[] loanPairs;
    private static final int LOAN = DictionaryIndex.Source.LOAN.ordinal();
    private final int[] ends = new int[4];

    private static final int PAIR_LIMIT = FuzzyLookup.MAX_KEYS_PER_NEEDLE;
    private final int[] pairRows = new int[4*PAIRS*PAIR_LIMIT];
    private final int[] pairSizes = new int[4*PAIRS];
    private final boolean[] unsupported = new boolean[4];

    // Non-ASCII code points are barriers. Only [a-z] probes can take this path.
    private static int letter(char c) { return c >= 'a' && c <= 'z' ? c - 'a' : -1; }

    static RomanPostings load(SQLiteDatabase db, int budget) {
        long n, chars, max;
        try (Cursor c = db.rawQuery("SELECT count(*),coalesce(sum(length(key)),0),max(entry),"
                + "min(entry),max(variant),min(variant) FROM lookup WHERE kind BETWEEN 0 AND 3", null)) {
            if (!c.moveToFirst()) return null;
            n = c.getLong(0);
            chars = c.getLong(1);
            max = c.getLong(2);
            if (n == 0 || max > 0x7fffff || c.getLong(3) <= 0 || c.getLong(4) > 255 || c.getLong(5) < 0
                    || n > 2000000 || chars > 32000000) return null;
        }
        // Each key contributes at most its character count in postings.
        if (8*n + 5*chars + max + 12L*STRIDE*4 + 1048576 > budget) return null;
        long spare = budget - (8*n + 5*chars + max + 12L*STRIDE*4 + 1048576);
        return new RomanPostings(db, (int)n, (int)chars, (int)max, Math.min(spare, 4L << 20));
    }

    private RomanPostings(SQLiteDatabase db, int n, int chars, int max, long budgetForPairs) {
        offsets = new int[n + 1];
        ids = new int[n];
        text = new byte[chars];
        lengths = new byte[max + 1];
        start = new int[4 * STRIDE + 1];
        try (Cursor c = db.rawQuery("SELECT id,word FROM words WHERE id BETWEEN 1 AND " + max, null)) {
            while (c.moveToNext()) {
                int size = DictionaryIndex.syllables(c.getString(1));
                lengths[c.getInt(0)] = (byte)Math.min(size, 255);
            }
        }
        int row = 0, pos = 0;
        try (Cursor c = db.rawQuery("SELECT kind,key,entry,variant FROM lookup WHERE kind BETWEEN 0 AND 3"
                + " ORDER BY kind,key,weight,entry,variant", null)) {
            while (c.moveToNext()) {
                int kind = c.getInt(0);
                String key = c.getString(1);
                ids[row] = (c.getInt(2) << 8) | c.getInt(3);
                for (int i = 0; i < key.length();) {
                    int cp = key.codePointAt(i);
                    int value = cp > 127 ? -1 : letter((char)cp);
                    if (value < 0 && cp != 0xe000) unsupported[kind] = true;
                    text[pos++] = (byte)value;
                    i += Character.charCount(cp);
                }
                offsets[++row] = pos;
                ends[kind] = row;
            }
        }
        if (row != n || pos != chars) throw new IllegalStateException("Unexpected posting size");
        for (int k = 1; k < 4; k++) ends[k] = Math.max(ends[k], ends[k-1]);
        // Trigrams already have full lists. For English edit distance we
        // also need full bigrams, because the length cutoff varies by input.
        int countPairs = 0;
        for (int r = ends[LOAN-1]; r < ends[LOAN]; r++)
            countPairs += Math.max(0, offsets[r+1]-offsets[r]-1);
        long extra = 4L*countPairs;
        loanPairs = extra <= budgetForPairs ? new int[countPairs] : null;
        if (loanPairs != null) {
            loanIndex(null);
            int used = 0;
            for (int j = 0; j < loanStart.length; j++) {
                int count = loanStart[j];
                loanStart[j] = used;
                used += count;
            }
            loanIndex(loanStart.clone());
        }
        indexPairs();
        index(null);
        int sum = 0;
        for (int i = 0; i < start.length; i++) {
            int count = start[i];
            start[i] = sum;
            sum += count;
        }
        postings = new int[sum];
        index(start.clone());
    }

    private void loanIndex(int[] cursor) {
        for (int row = ends[LOAN-1]; row < ends[LOAN]; row++) {
            for (int j = offsets[row]; j+1 < offsets[row+1]; j++) {
                if (text[j] < 0 || text[j+1] < 0) continue;
                int pair = text[j]*26 + text[j+1];
                if (cursor == null) loanStart[pair]++;
                else loanPairs[cursor[pair]++] = row;
            }
        }
    }

    boolean englishEdits(java.util.Set<String> edits, java.util.Set<String> result, CancellationSignal signal) {
        if (unsupported[LOAN]) return false;
        for (String key : edits) {
            if (signal != null) signal.throwIfCanceled();
            int row = lowerBound(LOAN, key);
            if (row < ends[LOAN] && compare(row, key, false) == 0) result.add(key);
        }
        if (result.size() > 1) {
            String[] sorted = result.toArray(new String[0]);
            Arrays.sort(sorted);
            result.clear();
            for (int i = 0; i < Math.min(96, sorted.length); i++) result.add(sorted[i]);
        }
        return true;
    }

    boolean englishGram(String key, int minimum, java.util.Set<String> result, CancellationSignal signal) {
        if (unsupported[LOAN] || loanPairs == null) return false;
        boolean pair = key.length() == 2;
        int at = pair ? letter(key.charAt(0))*26+letter(key.charAt(1)) : bucket(LOAN, key);
        int[] ranges = pair ? loanStart : start, rows = pair ? loanPairs : postings;
        int previous = -1, found = 0;
        for (int i = ranges[at]; i < ranges[at+1]; i++) {
            if ((i & 255) == 0 && signal != null) signal.throwIfCanceled();
            int row = rows[i];
            if (previous >= 0 && sameKey(row, previous)) continue;
            previous = row;
            int from = offsets[row], to = offsets[row+1];
            while (from < to && text[from] < 0) from++;
            while (to > from && text[to-1] < 0) to--;
            if (to-from < minimum) continue;
            result.add(spelling(row));
            if (++found == 24) break;
        }
        return true;
    }

    // Two-letter fuzzy infixes need only the first LIMIT distinct keys.
    // Precompute these small lists without building full bigram postings.
    private void indexPairs() {
        int row = 0;
        for (int kind = 0; kind < 4; kind++) {
            for (; row < ends[kind]; row++) {
                int from = offsets[row], to = offsets[row+1];
                if (to-from < 3) continue;
                int first = text[from]*26 + text[from+1];
                for (int j = from+1; j+1 < to; j++) {
                    if (text[j] < 0 || text[j+1] < 0) continue;
                    int pair = text[j]*26 + text[j+1];
                    if (text[from] >= 0 && text[from+1] >= 0 && pair == first) continue;
                    int at = kind*PAIRS + pair;
                    if (pairSizes[at] == PAIR_LIMIT) continue;
                    int slot = at*PAIR_LIMIT + pairSizes[at];
                    if (pairSizes[at] > 0 && sameKey(pairRows[slot-1], row)) continue;
                    pairRows[slot] = row;
                    pairSizes[at]++;
                }
            }
        }
    }

    private boolean sameKey(int a, int b) {
        int left = offsets[a], right = offsets[b];
        if (offsets[a+1]-left != offsets[b+1]-right) return false;
        while (left < offsets[a+1]) if (text[left++] != text[right++]) return false;
        return true;
    }

    private void index(int[] cursor) {
        int row = 0;
        for (int kind = 0; kind < 4; kind++) {
            int base = kind * STRIDE;
            for (; row < ends[kind]; row++) {
                int from = offsets[row], to = offsets[row + 1];
                if (from < to && text[from] >= 0) {
                    put(cursor, base + text[from], row);
                    if (from + 1 < to && text[from + 1] >= 0)
                        put(cursor, base + LETTERS + text[from] * 26 + text[from + 1], row);
                }
                for (int i = from; i + 2 < to; i++) {
                    int a = text[i], b = text[i+1], c = text[i+2];
                    if (a >= 0 && b >= 0 && c >= 0)
                        put(cursor, base + LETTERS + PAIRS + a * PAIRS + b * 26 + c, row);
                }
            }
        }
    }

    private void put(int[] cursor, int bucket, int row) {
        if (cursor == null) start[bucket]++;
        else postings[cursor[bucket]++] = row;
    }

    private int bucket(int kind, String key) {
        int base = kind * STRIDE;
        if (key.length() == 1) return base + letter(key.charAt(0));
        if (key.length() == 2) return base + LETTERS + letter(key.charAt(0)) * 26 + letter(key.charAt(1));
        int best = -1, size = Integer.MAX_VALUE;
        for (int i = 2; i < key.length(); i++) {
            int at = base + LETTERS + PAIRS + letter(key.charAt(i-2))*PAIRS
                    + letter(key.charAt(i-1))*26 + letter(key.charAt(i));
            int count = start[at+1] - start[at];
            if (count < size) { size = count; best = at; }
        }
        return best;
    }

    private int quality(int row, String key, boolean exactOnly) {
        int from = offsets[row], to = offsets[row+1], n = key.length();
        if (exactOnly && to-from != n) return -1;
        if (n < 3) return to-from == n ? 0 : 1;
        outer: for (int pos = from; pos <= to-n; pos++) {
            for (int j = 0; j < n; j++) if (text[pos+j] != letter(key.charAt(j))) continue outer;
            if (pos == from) return pos+n == to ? 0 : 1;
            return pos+n == to ? 3 : 2;
        }
        return -1;
    }

    // The scope marker sorts after Latin letters in SQLite BINARY order.
    // The encoded bytes use -1 for it, so compare unsigned.
    private int compare(int row, String key, boolean prefix) {
        int from = offsets[row], size = offsets[row+1]-from;
        for (int i = 0; i < size && i < key.length(); i++) {
            int diff = (text[from+i] & 255) - (letter(key.charAt(i)) & 255);
            if (diff != 0) return diff;
        }
        return prefix && size >= key.length() ? 0 : size-key.length();
    }

    private int lowerBound(int kind, String key) {
        int low = kind == 0 ? 0 : ends[kind-1], high = ends[kind];
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (compare(mid, key, false) < 0) low = mid+1;
            else high = mid;
        }
        return low;
    }

    private String spelling(int row) {
        int from = offsets[row], size = offsets[row+1]-from;
        char[] chars = new char[size];
        for (int i = 0; i < size; i++) {
            int letter = text[from+i];
            chars[i] = letter < 0 ? '\ue000' : (char)('a' + letter);
        }
        return new String(chars);
    }

    // Main spelling_keys docids are assigned in kind,key order. Preserve the
    // two independent SQL limits and only count distinct spellings.
    boolean variants(int kind, FuzzyRules.Needle needle, boolean indexed, int limit,
                     CancellationSignal signal, java.util.function.Consumer<String> emit) {
        String key = needle.text();
        boolean infix = indexed && !needle.unfinished() && key.length() >= 2;
        if (kind > 3 || unsupported[kind] || !FuzzyRules.asciiWord(key)
                || limit > PAIR_LIMIT) return false;
        String last = null;
        int count = 0;
        for (int row = lowerBound(kind, key); row < ends[kind] && compare(row, key, true) == 0; row++) {
            if ((row & 255) == 0 && signal != null) signal.throwIfCanceled();
            if (last != null && compare(row, last, false) == 0) continue;
            emit.accept(last = spelling(row));
            if (++count == limit) break;
        }
        if (!infix) return true;
        if (key.length() == 2) {
            int pair = kind*PAIRS + letter(key.charAt(0))*26 + letter(key.charAt(1));
            for (int i = 0; i < Math.min(limit, pairSizes[pair]); i++)
                emit.accept(spelling(pairRows[pair*PAIR_LIMIT+i]));
            return true;
        }
        int at = bucket(kind, key);
        count = 0;
        last = null;
        for (int i = start[at]; i < start[at+1]; i++) {
            if ((i & 255) == 0 && signal != null) signal.throwIfCanceled();
            int row = postings[i];
            if (last != null && compare(row, last, false) == 0) continue;
            if (quality(row, key, false) < 2) continue;
            emit.accept(last = spelling(row));
            if (++count == limit) break;
        }
        return true;
    }

    // Pack (entry,variant,channel,quality) in GROUP BY order. No ranking
    // takes place until we know that every probe in the batch is supported.
    long[] fuzzy(List<FuzzyLookup.Probe> batch, CancellationSignal signal) {
        ScriptPostings.Hits hits = new ScriptPostings.Hits();
        for (FuzzyLookup.Probe probe : batch) {
            if (signal != null) signal.throwIfCanceled();
            int kind = probe.key().source().ordinal();
            String key = probe.key().text();
            int quality = probe.tier()*4 + probe.position();
            if (kind > 3 || unsupported[kind] || quality < 0 || quality > 255) return null;
            for (int i = 0; i < key.length(); i++)
                if (key.charAt(i) != '\ue000' && letter(key.charAt(i)) < 0) return null;
            for (int row = lowerBound(kind, key); row < ends[kind] && compare(row, key, false) == 0; row++) {
                if ((row & 255) == 0 && signal != null) signal.throwIfCanceled();
                if (!hits.add(ids[row], kind, quality)) return null;
            }
        }
        return hits.sorted();
    }

    // Immutable main index only. Keep reusable sorted postings separate
    // from any user overlay, ranking, inflections, and final display cache.
    private record Batch(List<DictionaryIndex.Key> inputs, boolean exact, boolean shortOnly) {}
    private final java.util.LinkedHashMap<Batch, long[]> recent =
            new java.util.LinkedHashMap<>(128, .75f, true);
    private int retained;

    // DictionaryStore serializes index reads. Only complete scans are retained.
    long[] lookup(List<DictionaryIndex.Key> inputs, boolean exactOnly, boolean shortOnly, CancellationSignal signal) {
        if (signal != null) signal.throwIfCanceled();
        if (Runtime.getRuntime().maxMemory() < (320L << 20))
            return collect(inputs, exactOnly, shortOnly, signal);
        Batch key = new Batch(List.copyOf(inputs), exactOnly, shortOnly);
        long[] rows = recent.get(key);
        if (rows != null) return rows;
        rows = collect(inputs, exactOnly, shortOnly, signal);
        if (rows != null && rows.length >= 8) {
            recent.put(key, rows);
            retained += rows.length;
            while (retained > (4 << 20) / Long.BYTES || recent.size() > 512) {
                var oldest = recent.entrySet().iterator();
                retained -= oldest.next().getValue().length;
                oldest.remove();
            }
        }
        return rows;
    }

    // Sorted by entry, variant, kind and then quality, matching the GROUP BY
    // with MIN(quality). Keep the original order of evidence on ties.
    private long[] collect(List<DictionaryIndex.Key> inputs, boolean exactOnly, boolean shortOnly, CancellationSignal signal) {
        long[] matches = new long[128];
        int count = 0;
        for (DictionaryIndex.Key input : inputs) {
            int kind = input.source().ordinal();
            if (kind > 3 || !FuzzyRules.asciiWord(input.text())) return null;
            if (exactOnly && !unsupported[kind]) {
                String key = input.text();
                for (int row = lowerBound(kind, key); row < ends[kind] && compare(row, key, false) == 0; row++) {
                    if ((row & 255) == 0 && signal != null) signal.throwIfCanceled();
                    if (count == 65536) return null;
                    if (count == matches.length) matches = Arrays.copyOf(matches, count*2);
                    matches[count++] = ((long)ids[row] << 4) | (kind << 2);
                }
                continue;
            }
            int at = bucket(kind, input.text());
            int last = -1;
            for (int i = start[at]; i < start[at+1]; i++) {
                if ((i & 255) == 0 && signal != null) signal.throwIfCanceled();
                int row = postings[i];
                if (last == row) continue;
                last = row;
                int id = ids[row];
                if (shortOnly && (lengths[id >>> 8] & 255) > 1
                        && offsets[row+1]-offsets[row] != input.text().length()) continue;
                int q = quality(row, input.text(), exactOnly);
                if (q < 0) continue;
                if (count == 65536) return null;
                if (count == matches.length) matches = Arrays.copyOf(matches, count*2);
                matches[count++] = ((long)id << 4) | (kind << 2) | q;
            }
        }
        if (signal != null) signal.throwIfCanceled();
        Arrays.sort(matches, 0, count);
        int unique = 0;
        for (int i = 0; i < count; i++) {
            if (i == 0 || (matches[i] >>> 2) != (matches[i-1] >>> 2)) matches[unique++] = matches[i];
        }
        return Arrays.copyOf(matches, unique);
    }

    int length(long hit) { return lengths[(int)(hit >>> 12)] & 255; }

    long bytes() {
        return text.length + lengths.length + 4L*(loanStart.length + (loanPairs == null ? 0 : loanPairs.length) + pairSizes.length + pairRows.length + offsets.length + ids.length + start.length + postings.length);
    }
}
