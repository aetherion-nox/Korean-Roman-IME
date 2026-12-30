package io.github.aetherionnox.koreanroman.dict;

import android.content.Context;
import android.os.CancellationSignal;
import android.util.AtomicFile;

import io.github.aetherionnox.koreanroman.core.FuzzyConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.Locale;
import java.util.Map;

final class JapaneseReadings {
    private static final String EXACT = "japanese-exact.tsv";
    private static final String FOLDED = "japanese-folded.tsv";
    private static final int ROW_LIMIT = 160;
    private static final int MAX_SPELLINGS = 7;
    // Long forms first so gemination is preserved when the onset changes.
    private static final String[][] SPELLING_ALIASES = {
            {"ttya", "tcha"}, {"ttyu", "tchu"}, {"ttyo", "tcho"}, {"tti", "tchi"},
            {"ccha", "tcha"}, {"cchu", "tchu"}, {"ccho", "tcho"}, {"cchi", "tchi"},
            {"hhu", "ffu"}, {"zzi", "jji"}, {"ddi", "jji"}, {"ddu", "zzu"},
            {"zzya", "jja"}, {"zzyu", "jju"}, {"zzyo", "jjo"},
            {"ddya", "jja"}, {"ddyu", "jju"}, {"ddyo", "jjo"},
            {"sya", "sha"}, {"syu", "shu"}, {"syo", "sho"}, {"sye", "she"},
            {"tya", "cha"}, {"tyu", "chu"}, {"tyo", "cho"}, {"tye", "che"},
            {"zya", "ja"}, {"zyu", "ju"}, {"zyo", "jo"}, {"zye", "je"},
            {"dya", "ja"}, {"dyu", "ju"}, {"dyo", "jo"}, {"dye", "je"},
            {"jya", "ja"}, {"jyu", "ju"}, {"jyo", "jo"}, {"jye", "je"},
            {"si", "shi"}, {"ti", "chi"}, {"tu", "tsu"}, {"hu", "fu"},
            {"zi", "ji"}, {"di", "ji"}, {"du", "zu"},
            {"mb", "nb"}, {"mp", "np"}, {"mm", "nm"}
    };
    private static final int ALL_RULES = 7;
    private final File exact;
    private final File folded;
    private final Rows exactRows, foldedRows;
    private static final java.util.regex.Pattern DOUBLE =
            java.util.regex.Pattern.compile("([bcdfghjklmpqrstvwxyz])\\1+");

    // Sorted UTF-8 lines and 32-bit row offsets. Compare only the ASCII
    // probe during binary search, decode only the matching window.
    private static final class Rows {
        final byte[] bytes;
        final int[] starts;

        private Rows(byte[] data, int count) {
            bytes = data;
            starts = new int[count + 1];
            int row = 0;
            for (int i = 0; i < data.length; i++)
                if (data[i] == 10 && i + 1 < data.length) starts[++row] = i + 1;
            starts[count] = data.length;
        }

        static Rows load(File file, long budget) {
            long n = file.length();
            if (n < 1 || n > budget) return null;
            try (var input = new java.io.DataInputStream(new java.io.FileInputStream(file))) {
                byte[] data = new byte[(int)n];
                input.readFully(data);
                if (input.read() != -1) return null;
                int count = 1;
                for (int i = 0; i + 1 < data.length; i++) if (data[i] == 10) count++;
                return n + 4L*(count+1) > budget ? null : new Rows(data, count);
            } catch (IOException ignored) { return null; }
        }

        int lowerBound(String key) {
            int low = 0, high = starts.length - 1;
            while (low < high) {
                int mid = (low + high) >>> 1;
                int pos = starts[mid], end = starts[mid+1];
                int j = 0;
                while (j < key.length() && pos < end && bytes[pos] == key.charAt(j)) { pos++; j++; }
                if (j < key.length() && (pos == end || (bytes[pos] & 255) < key.charAt(j))) low = mid+1;
                else high = mid;
            }
            return low;
        }

        String line(int row) {
            if (row >= starts.length - 1) return null;
            int start = starts[row], end = starts[row+1];
            if (bytes[end-1] == 10) end--;
            return ReadingCursor.decode(bytes, start, end - start);
        }
    }

    static JapaneseReadings prepare(Context context, File root) throws IOException {
        // Version the cache separately from the user-replaceable Korean dictionary.
        File exact = prepareFile(context, root, EXACT);
        File folded = prepareFile(context, root, FOLDED);
        return exact == null || folded == null ? null : new JapaneseReadings(exact, folded);
    }

    private static File prepareFile(Context context, File root, String name) throws IOException {
        String hash = DictionaryStore.bundledRevision(context, name.substring(0, name.length() - 4));
        File file = new File(root, "jmdict-" + (hash.isEmpty() ? "20261123" : hash) + "-" + name);
        if (file.isFile()) return file;
        InputStream input;
        try {
            input = context.getAssets().open(name);
        } catch (java.io.FileNotFoundException absent) {
            return null;
        }
        try (InputStream in = input) {
            AtomicFile destination = new AtomicFile(file);
            FileOutputStream out = destination.startWrite();
            try {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                destination.finishWrite(out);
            } catch (IOException | RuntimeException error) {
                destination.failWrite(out);
                throw error;
            }
        }
        File[] obsolete = root.listFiles((directory, filename) -> filename.startsWith("jmdict-")
                && filename.endsWith("-" + name) && !filename.equals(file.getName()));
        if (obsolete != null) for (File previous : obsolete) previous.delete();
        return file;
    }

    JapaneseReadings(File exact, File folded) {
        this.exact = exact;
        this.folded = folded;
        Runtime heap = Runtime.getRuntime();
        long spare = heap.maxMemory() - heap.totalMemory() + heap.freeMemory();
        long budget = heap.maxMemory() >= (256L << 20) ? Math.min(10L << 20, spare / 12) : 0;
        exactRows = Rows.load(exact, budget);
        foldedRows = Rows.load(folded, budget);
    }

    static String normalize(String raw) {
        String text = Normalizer.normalize(raw.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "").replace("'", "").replace("’", "");
        return text.matches("[a-z-]{2,64}") ? text : "";
    }

    static String fold(String word, int rules) {
        if ((rules & 1) != 0) word = DOUBLE.matcher(word.replace("tch", "ch")).replaceAll("$1");
        if ((rules & 2) != 0) word = word.replace("-", "");
        if ((rules & 4) == 0) return word;
        StringBuilder shortVowels = new StringBuilder(word.length());
        for (int i = 0; i < word.length(); i++) {
            char first = word.charAt(i);
            shortVowels.append(first);
            if (i + 1 == word.length() || "aeiou".indexOf(first) < 0) continue;
            char second = word.charAt(i + 1);
            if (first == second || first == 'o' && second == 'u' || first == 'e' && second == 'i') i++;
        }
        return shortVowels.toString();
    }

    private record SpellingPart(String literal, String replacement) {}

    static List<String> spellings(String needle) {
        List<SpellingPart> parts = new ArrayList<>();
        for (int pos = 0; pos < needle.length();) {
            String[] alias = null;
            for (String[] pair : SPELLING_ALIASES) {
                if (needle.startsWith(pair[0], pos)) {
                    alias = pair;
                    break;
                }
            }
            if (alias != null) {
                parts.add(new SpellingPart(alias[0], alias[1]));
                pos += alias[0].length();
            } else {
                parts.add(new SpellingPart(needle.substring(pos, pos + 1), null));
                pos++;
            }
        }
        Set<String> spellings = new LinkedHashSet<>();
        spellings.add(needle);
        spellings.add(render(parts, -1, true));
        for (int i = 0; i < parts.size() && spellings.size() < MAX_SPELLINGS; i++) {
            if (parts.get(i).replacement() == null) continue;
            spellings.add(render(parts, i, false));
            if (spellings.size() < MAX_SPELLINGS) spellings.add(render(parts, i, true));
        }
        return new ArrayList<>(spellings);
    }

    private static String render(List<SpellingPart> parts, int exception, boolean replace) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            SpellingPart part = parts.get(i);
            out.append(part.replacement() != null && (replace != (i == exception))
                    ? part.replacement() : part.literal());
        }
        return out.toString();
    }

    Map<String, Integer> find(String raw, boolean fuzzy, boolean exactOnly, FuzzyConfig options,
                              CancellationSignal signal) {
        Map<String, Integer> result = new LinkedHashMap<>();
        String needle = normalize(raw);
        if (needle.isEmpty()) return result;
        int rules = (options.enabled(FuzzyConfig.Rule.JP_GEMINATE) ? 1 : 0)
                | (options.enabled(FuzzyConfig.Rule.JP_KATAKANA) ? 2 : 0)
                | (options.enabled(FuzzyConfig.Rule.JP_HIRAGANA) ? 4 : 0);
        if (fuzzy && (!options.enabled(FuzzyConfig.MASTER) || rules == 0)) return result;
        List<String> spellings = spellings(needle);
        Rows rows = fuzzy ? foldedRows : exactRows;
        try (ReadingCursor file = rows == null ? new ReadingCursor(fuzzy ? folded : exact) : null) {
            for (int i = 0; i < spellings.size(); i++) {
                String spelling = spellings.get(i);
                int limit = i == 0 ? ROW_LIMIT : 36;
                query(file, rows, result, spelling, spellings, fuzzy, exactOnly, rules, limit, signal);
            }
        } catch (IOException unavailable) {
            // A missing reading index leaves the configured Korean, pinyin and loan channels usable.
        }
        return result;
    }

    private static void query(ReadingCursor file, Rows rows, Map<String, Integer> result, String spelling,
                              List<String> spellings, boolean fuzzy, boolean exactOnly, int rules,
                              int limit, CancellationSignal signal) throws IOException {
        String probe = fuzzy ? fold(spelling, ALL_RULES) : spelling;
        if (probe.length() < 2) return;
        String comparison = fuzzy ? fold(spelling, rules) : spelling;
        String keyStart = probe + "\t";
        int start = 0;
        if (rows != null) start = rows.lowerBound(keyStart);
        else file.seek(lowerBound(file, keyStart));
        for (int i = 0; i < limit; i++) {
            if (signal != null) signal.throwIfCanceled();
            String row = rows == null ? file.readLine() : rows.line(start + i);
            if (row == null || !row.startsWith(probe)) break;
            // Exact TSV keys are sorted, with TAB before any continuation letter.
            if (exactOnly && !fuzzy && (row.length() == probe.length() || row.charAt(probe.length()) != '\t')) break;
            String[] fields = row.split("\t");
            if (fields.length != (fuzzy ? 3 : 2)) continue;
            String reading = fields[fuzzy ? 1 : 0];
            String key = fuzzy ? fold(reading, rules) : reading;
            if (fuzzy && spellings.stream().anyMatch(reading::startsWith)) continue;
            if (!key.equals(comparison) && (exactOnly || !key.startsWith(comparison))) continue;
            String hanja = fields[fields.length - 1];
            int quality = (fuzzy ? 4 : 0) + (key.equals(comparison) ? 0 : 1);
            result.merge(hanja, quality, Math::min);
        }
    }

    // RandomAccessFile.readLine() issues a native read for every byte. Keep one
    // page per active query and decode UTF-8 only after assembling the whole row.
    static final class ReadingCursor implements AutoCloseable {
        private final RandomAccessFile file;
        private final byte[] page = new byte[4096];
        private long base = -1;
        private long pos;
        private int size;

        ReadingCursor(File source) throws IOException {
            file = new RandomAccessFile(source, "r");
        }

        long length() throws IOException { return file.length(); }
        long getFilePointer() { return pos; }
        void seek(long next) { pos = next; }

        int read() throws IOException {
            if (pos < base || pos >= base + size) {
                base = pos;
                file.seek(pos);
                size = file.read(page);
                if (size <= 0) return -1;
            }
            return page[(int) (pos++ - base)] & 255;
        }

        String readLine() throws IOException {
            java.io.ByteArrayOutputStream parts = null;
            for (;;) {
                int first = read();
                if (first < 0) {
                    if (parts == null) return null;
                    break;
                }
                int start = (int) (pos - base - 1);
                int end = start;
                while (end < size && page[end] != '\n') end++;
                int count = end - start;
                pos = base + end + (end < size ? 1 : 0);
                if (end < size && parts == null) return decode(page, start, count);
                if (parts == null) parts = new java.io.ByteArrayOutputStream();
                parts.write(page, start, count);
                if (end < size) break;
            }
            return decode(parts.toByteArray(), 0, parts.size());
        }

        private static String decode(byte[] bytes, int start, int count) {
            if (count > 0 && bytes[start + count - 1] == '\r') count--;
            return new String(bytes, start, count, StandardCharsets.UTF_8);
        }

        @Override public void close() throws IOException { file.close(); }
    }

    private static long lowerBound(ReadingCursor file, String key) throws IOException {
        long low = 0, high = file.length();
        while (low < high) {
            long mid = (low + high) >>> 1;
            if (mid == 0) file.seek(0);
            else {
                file.seek(mid - 1);
                if (file.read() != '\n') file.readLine();
            }
            long start = file.getFilePointer();
            String line = start < high ? file.readLine() : null;
            if (line == null || line.compareTo(key) >= 0) high = mid;
            else low = file.getFilePointer();
        }
        return low;
    }
}
