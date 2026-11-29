package io.github.aetherionnox.koreanroman.core;

import java.util.Collections;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.EnumMap;
import java.util.Locale;

public final class BuiltinPredicates {
    public record Entry(String pos, List<String> forms) {}
    public static final List<String> ENDINGS = Arrays.asList("다", "고", "지", "지만", "면", "으면", "니까", "으니까",
            "아", "어", "아요", "어요", "요", "습니다", "ㅂ니다", "겠다", "겠습니다", "는", "은", "을", "ㄴ", "ㄹ");
    private static final Map<String, Entry> ENTRIES = entries();

    private static final Map<Romanizer.Scheme, Map<String, String>> ALIASES = aliases();

    private BuiltinPredicates() {}

    public static String romanAlias(String raw, Romanizer.Scheme scheme) {
        return ALIASES.get(scheme).get(raw.toLowerCase(Locale.ROOT));
    }

    private static Map<Romanizer.Scheme, Map<String, String>> aliases() {
        Map<Romanizer.Scheme, Map<String, String>> schemes = new EnumMap<>(Romanizer.Scheme.class);
        for (Romanizer.Scheme scheme : Romanizer.Scheme.values()) {
            Map<String, String> values = new HashMap<>();
            for (String lemma : ENTRIES.keySet()) {
                for (String spelling : Romanizer.spellings(lemma, scheme))
                    values.merge(spelling, lemma, (first, other) -> first.equals(other) ? first : "");
            }
            values.values().removeAll(Collections.singleton(""));
            schemes.put(scheme, values);
        }
        return schemes;
    }

    public static Entry find(String word) {
        Entry entry = ENTRIES.get(word);
        if (entry != null) return entry;
        for (String suffix : new String[]{"스럽다", "답다", "롭다"}) {
            if (word.endsWith(suffix)) return ENTRIES.get(suffix);
        }
        return null;
    }

    private static Map<String, Entry> entries() {
        Map<String, Entry> result = new HashMap<>();
        add(result, "동사", "하다", "되다", "시키다", "거리다", "대다", "뜨리다", "트리다", "지다",
                "먹다", "쓰다", "살다", "공부하다", "운동하다", "가다", "오다", "두다", "놓다", "주다",
                "보다", "버리다", "내다", "말다", "드리다", "일하다", "말하다", "시작하다");
        add(result, "형용사", "아니다", "있다", "없다", "같다", "싶다", "않다", "못하다", "조용하다",
                "스럽다", "답다", "롭다");
        add(result, "지정사", "이다");
        result.put("듣다", new Entry("동사", Arrays.asList("들어")));
        result.put("걷다", new Entry("동사", Arrays.asList("걸어")));
        result.put("돕다", new Entry("동사", Arrays.asList("도와")));
        result.put("춥다", new Entry("형용사", Arrays.asList("추워")));
        result.put("짓다", new Entry("동사", Arrays.asList("지어")));
        result.put("모르다", new Entry("동사", Arrays.asList("몰라")));
        result.put("그렇다", new Entry("형용사", Arrays.asList("그래")));
        return Collections.unmodifiableMap(result);
    }

    private static void add(Map<String, Entry> result, String pos, String... words) {
        for (String word : words) result.put(word, new Entry(pos, Collections.emptyList()));
    }
}
