package io.github.aetherionnox.koreanroman.dict;

import android.content.Context;
import android.util.SparseArray;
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
        StringBuilder out = new StringBuilder();
        Normalizer.normalize(text, Normalizer.Form.NFKC).codePoints()
                .filter(c -> !Character.isWhitespace(c) && c != '-' && c != '^' && c != '\'' && c != '’')
                .forEach(out::appendCodePoint);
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

    List<String> readings(String hanja) {
        List<String> cached = readingsCache.get(hanja);
        if (cached != null) return cached;
        Map<String, Integer> variants = new LinkedHashMap<>();
        variants.put("", 0);
        for (int cp : hanja.codePoints().toArray()) {
            if (Character.isWhitespace(cp)) continue;
            String[] options = readings.get(cp);
            if (options == null && !Origin.isHanja(cp)) continue;
            if (options == null) {
                String[] alternates = hanVariants.get(cp);
                if (alternates != null) {
                    for (String alternate : alternates) {
                        options = readings.get(alternate.codePointAt(0));
                        if (options != null) break;
                    }
                }
                if (options == null) {
                    readingsCache.put(hanja, Collections.emptyList());
                    return Collections.emptyList();
                }
            }
            variants = extend(variants, options, MAX_READINGS);
        }
        List<String> result = new ArrayList<>(variants.keySet());
        readingsCache.put(hanja, result);
        return result;
    }

    private static Map<String, Integer> extend(Map<String, Integer> prefixes, String[] options, int limit) {
        if (prefixes.size() == 1 && options.length == 1) {
            Map.Entry<String, Integer> only = prefixes.entrySet().iterator().next();
            Map<String, Integer> result = new LinkedHashMap<>();
            result.put(only.getKey() + options[0], only.getValue());
            return result;
        }
        Map<String, Integer> words = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> prefix : prefixes.entrySet()) {
            for (int i = 0; i < Math.min(options.length, limit); i++)
                words.merge(prefix.getKey() + options[i], prefix.getValue() + i, Math::min);
        }
        if (words.size() == 1) return words;
        Map<String, Integer> result = new LinkedHashMap<>();
        words.entrySet().stream().sorted(Map.Entry.comparingByValue()).limit(limit)
                .forEach(entry -> result.put(entry.getKey(), entry.getValue()));
        return result;
    }
}
