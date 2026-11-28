package io.github.aetherionnox.koreanroman.dict;

import io.github.aetherionnox.koreanroman.core.Hangul;
import io.github.aetherionnox.koreanroman.core.Origin;

import java.text.Normalizer;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.Predicate;

final class CustomEntryValidator {
    private static final List<String> NATIVE_ENDINGS = java.util.Arrays.asList(
            "스럽다", "답다", "롭다", "하다", "되다", "시키다", "적");
    private static final Set<Integer> INITIAL_VOWELS = new java.util.HashSet<>(java.util.Arrays.asList(2, 3, 6, 7, 12, 16, 17, 20));

    private final IntFunction<String> koreanReadings;

    CustomEntryValidator(IntFunction<String> koreanReadings) {
        this.koreanReadings = koreanReadings;
    }

    record Checked(String prototype, String origin, String definition, String indexOrigin,
                   List<List<Origin.Segment>> segments, String error, String warning) {}

    Checked check(String prototype, String origin, String definition) {
        if (unsafe(prototype) || unsafe(origin)) return error("原型和词源不能包含控制字符");
        prototype = clean(prototype);
        origin = clean(origin);
        definition = clean(definition);
        if (prototype.isEmpty() || origin.isEmpty()) return error("请填写原型和词源");
        if (!prototype.matches("[가-힣]+(?:[ \\-^·ㆍ・][가-힣]+)*"))
            return error("原型必须是合法的韩语谚文词条");
        if (prototype.length() > 80 || origin.length() > 220 || definition.length() > 4000)
            return error("词条内容超过长度限制");
        if (!origin.codePoints().allMatch(CustomEntryValidator::originCharacter)
                || !origin.codePoints().anyMatch(Character::isLetter))
            return error("词源格式无效");

        String surface = DictionaryIndex.surface(prototype);
        if (!surface.matches("[가-힣]+(?: [가-힣]+)*"))
            return error("原型必须是合法的韩语谚文词条");
        String spelling = origin;
        String[] alternatives = origin.split("/", -1);
        boolean hanjaAlternatives = alternatives.length > 1 && java.util.Arrays.stream(alternatives)
                .allMatch(part -> !part.trim().isEmpty() && part.trim().codePoints().allMatch(Origin::isHanja));
        if (hanjaAlternatives) {
            List<List<Origin.Segment>> segments = new java.util.ArrayList<>();
            String warning = "";
            for (String alternative : alternatives) {
                Checked option = check(prototype, alternative, definition);
                if (!option.error().isEmpty()) return option;
                for (List<Origin.Segment> variant : option.segments())
                    if (!segments.contains(variant)) segments.add(variant);
                if (!option.warning().isEmpty()) warning = option.warning();
            }
            return new Checked(prototype, origin, definition, origin, segments, "", warning);
        }
        boolean onlyHanja = origin.codePoints().allMatch(Origin::isHanja);
        if (onlyHanja) {
            int difference = (int) surface.chars().filter(Hangul::isSyllable).count()
                    - origin.codePointCount(0, origin.length());
            if (difference != 0) {
                String ending = null;
                for (String suffix : NATIVE_ENDINGS) {
                    if (suffix.length() == difference && surface.endsWith(suffix)
                            && Hangul.isSyllable(surface.charAt(surface.length() - suffix.length() - 1))) {
                        ending = suffix;
                        break;
                    }
                }
                if (ending == null) return error("谚文音节数与汉字数不一致");
                spelling += ending;
            }
        }

        if (surface.equals(DictionaryIndex.surface(spelling)))
            return new Checked(prototype, origin, definition, surface, java.util.Collections.emptyList(), "", "");
        Predicate<Origin.Segment> plausible = segment -> pronunciation(surface, segment) != -1;
        List<List<Origin.Segment>> aligned = Origin.variants(surface, spelling, plausible).stream()
                .filter(parts -> parts.stream().allMatch(plausible)).collect(java.util.stream.Collectors.toList());
        if (aligned.isEmpty()) {
            if (Origin.variants(surface, spelling, plausible, true).stream()
                    .anyMatch(parts -> parts.stream().allMatch(plausible)))
                return new Checked(prototype, origin, definition, spelling, java.util.Collections.emptyList(), "", "无法唯一确定词源分段");
            return error(Origin.variants(surface, spelling, part -> true, true).isEmpty()
                    ? "词源各部分无法与原型对齐" : "汉字读音与对应谚文不匹配");
        }
        boolean known = aligned.stream().anyMatch(parts ->
                parts.stream().filter(p -> p.kind() == Origin.Kind.HANJA)
                        .allMatch(p -> pronunciation(surface, p) == 1));
        return new Checked(prototype, origin, definition, spelling, aligned, "",
                known ? "" : "部分汉字缺少可验证的韩语读音");
    }

    private int pronunciation(String surface, Origin.Segment segment) {
        if (segment.kind() != Origin.Kind.HANJA) return 1;
        int status = 1;
        int index = segment.start();
        for (int cp : segment.spelling().codePoints().toArray()) {
            while (index < segment.end() && !Hangul.isSyllable(surface.charAt(index))) index++;
            if (index == segment.end()) return -1;
            String readings = koreanReadings.apply(cp);
            String compatibility = Normalizer.normalize(new String(Character.toChars(cp)), Normalizer.Form.NFKC);
            if (compatibility.codePointAt(0) != cp) {
                String additional = koreanReadings.apply(compatibility.codePointAt(0));
                if (additional != null) readings = (readings == null ? "" : readings) + additional;
            }
            if (readings == null || readings.isEmpty()) status = 0;
            else {
                char sound = surface.charAt(index);
                boolean initial = index == 0 || !Hangul.isSyllable(surface.charAt(index - 1));
                if (readings.chars().noneMatch(r -> matches((char) r, sound, initial))) return -1;
            }
            index++;
        }
        return status;
    }

    // Adapted from korean-web-annotator's hanja-reading-check.js.
    private static boolean matches(char reading, char sound, boolean initial) {
        if (reading == sound) return true;
        if (Hangul.vowel(reading) != Hangul.vowel(sound) || Hangul.coda(reading) != Hangul.coda(sound))
            return false;
        int from = Hangul.initial(reading), to = Hangul.initial(sound);
        boolean front = INITIAL_VOWELS.contains(Hangul.vowel(reading));
        if (initial) return (from == 5 && to == (front ? 11 : 2)) || (from == 2 && front && to == 11);
        return (from == 11 && front && (to == 5 || to == 2)) || (from == 2 && to == 5);
    }

    private static Checked error(String message) {
        return new Checked("", "", "", "", java.util.Collections.emptyList(), message, "");
    }

    private static String clean(String text) {
        return Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFC).replaceAll("^[\\s\\p{Z}]+|[\\s\\p{Z}]+$", "");
    }

    private static boolean unsafe(String text) {
        return text != null && text.codePoints().anyMatch(cp -> {
            int type = Character.getType(cp);
            return type == Character.CONTROL || type == Character.FORMAT || type == Character.SURROGATE
                    || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR;
        });
    }

    private static boolean originCharacter(int cp) {
        int type = Character.getType(cp);
        return Character.isLetterOrDigit(cp) || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK || type == Character.SPACE_SEPARATOR
                || "-‐‑'’.,·ㆍ・/".indexOf(cp) >= 0;
    }
}
