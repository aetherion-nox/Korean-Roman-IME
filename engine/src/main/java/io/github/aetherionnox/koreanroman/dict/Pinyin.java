package io.github.aetherionnox.koreanroman.dict;

import android.content.Context;
import android.util.SparseArray;
import io.github.aetherionnox.koreanroman.core.Hangul;
import io.github.aetherionnox.koreanroman.core.Origin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class Pinyin {
    private static final int MAX_READINGS = 32;
    private static final int CACHE_SIZE = 4096;
    private final Map<String, List<String>> readingsCache = cache();
    private final Map<String, List<String>> variantsCache = cache();
    private static Map<String, List<String>> cache() {
        return new LinkedHashMap<String, List<String>>(256, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, List<String>> eldest) {
                return size() > CACHE_SIZE;
            }
        };
    }
    private final SparseArray<String[]> readings = new SparseArray<>();
    private final SparseArray<String[]> hanVariants = new SparseArray<>();

    Pinyin(Context context) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open("unihan-pinyin.tsv"), StandardCharsets.US_ASCII))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] fields = line.split("\t", -1);
                int cp = Integer.parseInt(fields[0], 16);
                if (!fields[1].isEmpty()) readings.append(cp, fields[1].split(","));
                if (fields[2].isEmpty()) continue;
                String[] variants = fields[2].split(",");
                for (int i = 0; i < variants.length; i++)
                    variants[i] = new String(Character.toChars(Integer.parseInt(variants[i], 16)));
                hanVariants.append(cp, variants);
            }
        }
    }

    static SparseArray<String> koreanReadings(Context context) throws IOException {
        SparseArray<String> map = new SparseArray<>();
        try (var file = new BufferedReader(new InputStreamReader(
                context.getAssets().open("unihan-korean.tsv"), StandardCharsets.UTF_8))) {
            for (String line; (line = file.readLine()) != null;) {
                int tab = line.indexOf('\t');
                if (tab > 0) map.put(Integer.parseInt(line.substring(0, tab), 16), line.substring(tab + 1));
            }
        }
        return map;
    }

    static String key(String text) {
        String lower = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFC)
                .replace("u:", "v").replaceAll("[üǖǘǚǜ]", "v");
        return latinKey(lower);
    }

    static String latinKey(String text) {
        StringBuilder out = new StringBuilder();
        Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD).codePoints()
                .filter(Character::isLetterOrDigit).forEach(out::appendCodePoint);
        return out.toString();
    }

    static String koreanKey(String text) {
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (!Hangul.isSyllable(c)
                    && (c < 0x4E00 || c > 0x9FFF)) break;
            i++;
        }
        if (i == text.length()) return text;
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        StringBuilder out = new StringBuilder(normalized.length());
        for (int pos = 0; pos < normalized.length();) {
            int c = normalized.codePointAt(pos);
            if (!Character.isWhitespace(c) && c != '-' && c != '^' && c != '\'' && c != '’')
                out.appendCodePoint(c);
            pos += Character.charCount(c);
        }
        return out.toString();
    }

    List<String> hanjaKeys(String text) {
        List<String> cached = variantsCache.get(text);
        if (cached != null) return cached;
        Map<String, Integer> variants = new LinkedHashMap<>();
        variants.put("", 0);
        for (int cp : text.codePoints().toArray()) {
            if (Character.isWhitespace(cp)) continue;
            String same = new String(Character.toChars(cp));
            String[] alternates = hanVariants.get(cp);
            String[] options = new String[alternates == null ? 1 : alternates.length + 1];
            options[0] = same;
            if (alternates != null) System.arraycopy(alternates, 0, options, 1, alternates.length);
            variants = extend(variants, options, 12);
        }
        List<String> result = new ArrayList<>(variants.keySet());
        variantsCache.put(text, result);
        return result;
    }

    List<String> scopedReadings(String key) {
        boolean before = key.startsWith("\uE000"), after = key.endsWith("\uE000");
        String origin = key.replace("\uE000", "");
        if (!origin.codePoints().allMatch(Origin::isHanja)) return Collections.emptyList();
        List<String> spellings = readings(origin);
        if (!before && !after) return spellings;
        List<String> scoped = new ArrayList<>(spellings.size());
        for (String spelling : spellings) scoped.add((before ? "\uE000" : "") + spelling + (after ? "\uE000" : ""));
        return scoped;
    }

    // A cheap conservative test for an exact match. The real ranked spelling
    // expansion below is still authoritative, including its existing variant cap.
    boolean couldReadExactly(String origin, String roman) {
        if (origin.startsWith("\uE000") || origin.endsWith("\uE000")) return false;
        int syllables = origin.codePointCount(0, origin.length());
        if (syllables > roman.length()) return false;
        // Bound the exploratory recursion on unusual long/polyphonic origins.
        if (syllables > 4) return true;
        if (origin.length() == 1) {
            String[] options = readingOptions(origin.charAt(0));
            if (options != null) for (String option : options) if (roman.equals(option)) return true;
            return false;
        }
        return couldReadExactly(origin, 0, roman, 0);
    }

    private boolean couldReadExactly(String origin, int hanja, String roman, int offset) {
        if (hanja == origin.length()) return offset == roman.length();
        if (offset >= roman.length()) return false;
        int cp = origin.codePointAt(hanja), next = hanja + Character.charCount(cp);
        String[] options = readingOptions(cp);
        if (options != null) for (String option : options)
            if (roman.startsWith(option, offset) && couldReadExactly(origin, next, roman, offset + option.length()))
                return true;
        return false;
    }

    private String[] readingOptions(int cp) {
        String[] options = readings.get(cp);
        if (options != null) return options;
        String[] alternates = hanVariants.get(cp);
        if (alternates != null) for (String alternate : alternates) {
            options = readings.get(alternate.codePointAt(0));
            if (options != null) break;
        }
        return options;
    }

    List<String> readings(String hanja) {
        List<String> cached = readingsCache.get(hanja);
        if (cached != null) return cached;
        Map<String, Integer> variants = new LinkedHashMap<>();
        variants.put("", 0);
        for (int cp : hanja.codePoints().toArray()) {
            if (Character.isWhitespace(cp)) continue;
            if (!Origin.isHanja(cp) && readings.get(cp) == null) continue;
            String[] options = readingOptions(cp);
            if (options == null) {
                readingsCache.put(hanja, Collections.emptyList());
                return Collections.emptyList();
            }
            variants = extend(variants, options, MAX_READINGS);
        }
        List<String> result = new ArrayList<>(variants.keySet());
        readingsCache.put(hanja, result);
        return result;
    }

    private static Map<String, Integer> extend(Map<String, Integer> prefixes, String[] options, int limit) {
        if (options.length == 1) {
            // A common suffix cannot create duplicates or change the ranked order.
            Map<String, Integer> result = new LinkedHashMap<>();
            for (Map.Entry<String, Integer> prefix : prefixes.entrySet())
                result.put(prefix.getKey() + options[0], prefix.getValue());
            return result;
        }
        Map<String, Integer> words = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> prefix : prefixes.entrySet()) {
            for (int i = 0; i < Math.min(options.length, limit); i++)
                words.merge(prefix.getKey() + options[i], prefix.getValue() + i, Math::min);
        }
        if (words.size() == 1) return words;
        List<Map.Entry<String, Integer>> ranked = new ArrayList<>(words.entrySet());
        ranked.sort(Map.Entry.comparingByValue());
        Map<String, Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(ranked.size(), limit); i++) {
            Map.Entry<String, Integer> entry = ranked.get(i);
            result.put(entry.getKey(), entry.getValue());
        }
        return result;
    }
}
