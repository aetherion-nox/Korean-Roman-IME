package io.github.aetherionnox.koreanroman.dict;

import io.github.aetherionnox.koreanroman.core.*;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;

/** Presentation order shared by both input services. */
public final class Candidates {
    public record Row(Candidate candidate, int badges) {}
    private Candidates() {}

    public static List<Row> rows(String raw, String mechanical, List<DictionaryStore.Hit> hits) {
        return rows(raw, mechanical, hits, List.of());
    }

    public static List<Row> rows(String raw, String mechanical, List<DictionaryStore.Hit> hits,
                                 List<String> alternatives) {
        List<Row> rows = new ArrayList<>();
        if (raw.isEmpty()) return rows;
        if (!mechanical.isEmpty()) rows.add(new Row(plain(mechanical, hits), 0));
        if (!raw.equals(mechanical)) rows.add(new Row(plain(raw, hits), 0));
        return appendRows(rows, mechanical, raw, hits, alternatives, false);
    }

    public static List<Row> rows(String raw, String mechanical, List<DictionaryStore.Hit> hits,
                                 List<String> alternatives, boolean direct) {
        if (!direct) return rows(raw, mechanical, hits, alternatives);
        List<Row> rows = new ArrayList<>();
        if (raw.isEmpty()) return rows;
        Set<String> fixed = new LinkedHashSet<>();
        if (!mechanical.isEmpty() && fixed.add(mechanical)) rows.add(new Row(plain(mechanical, hits), 0));
        for (String alternate : alternatives)
            if (!alternate.isEmpty() && fixed.add(alternate)) rows.add(new Row(plain(alternate, hits), 0));
        if (fixed.add(raw)) rows.add(new Row(plain(raw, hits), 0));
        return appendRows(rows, mechanical, raw, hits, List.of(), true);
    }

    private static List<Row> appendRows(List<Row> rows, String mechanical, String raw,
                                        List<DictionaryStore.Hit> hits, List<String> alternatives, boolean direct) {
        Set<String> pinnedWords = new LinkedHashSet<>();
        for (Row row : rows) pinnedWords.add(row.candidate().word());
        if (direct) {
            for (String alternate : alternatives)
                if (pinnedWords.add(alternate)) rows.add(new Row(plain(alternate, hits), 0));
        }
        for (DictionaryStore.Hit hit : hits) {
            Candidate item = hit.candidate();
            // Letter-name dictionary rows (ㄲ from "ssanggiyeok", ㄴ from "nieun", …)
            // belong in jamo mode, not ordinary Hangul composition.
            if (item.segments().isEmpty() && Hangul.isJamoOnly(item.word())) continue;
            if (!(item.segments().isEmpty() && pinnedWords.contains(item.word())))
                rows.add(new Row(item, hit.badges()));
        }
        if (!direct) {
            Set<String> words = new LinkedHashSet<>();
            for (Row row : rows) words.add(row.candidate().word());
            for (String alternate : alternatives)
                if (words.add(alternate)) rows.add(new Row(Candidate.plain(alternate), 0));
        }
        return rows;
    }

    private static Candidate plain(String surface, List<DictionaryStore.Hit> hits) {
        for (DictionaryStore.Hit hit : hits)
            if (hit.candidate().segments().isEmpty() && surface.equals(hit.candidate().word())) return hit.candidate();
        return Candidate.plain(surface);
    }

    public static String predicatePos(Candidate candidate) {
        String pos = candidate.pos();
        if (!pos.isEmpty() && !pos.equals("접사")) return pos;
        BuiltinPredicates.Entry entry = BuiltinPredicates.find(candidate.word());
        return entry == null ? pos : entry.pos();
    }

    public static Candidate exactPredicate(List<DictionaryStore.Hit> hits, String surface) {
        for (DictionaryStore.Hit hit : hits) {
            Candidate candidate = hit.candidate();
            if (hit.exact() && candidate.variant() >= 0 && candidate.word().equals(surface)
                    && Conjugator.supports(surface, candidate.pos())) return candidate;
        }
        return null;
    }

    public static Candidate menuPredicate(Candidate item, List<DictionaryStore.Hit> hits,
                                          String raw, Romanizer.Scheme scheme, boolean aliases) {
        String word = item.word();
        Candidate exact = exactPredicate(hits, word);
        if (exact != null) return exact;
        if (Conjugator.supports(word, predicatePos(item))) return item;
        String alias = aliases ? BuiltinPredicates.romanAlias(raw, scheme) : null;
        if (alias != null) {
            Candidate dictionary = exactPredicate(hits, alias);
            return dictionary == null ? Candidate.plain(alias) : dictionary;
        }
        if (hasExactNonPredicate(item, hits)) return null;
        for (DictionaryStore.Hit hit : hits)
            if (matchesPredicate(hit, word)) return hit.candidate();
        return null;
    }

    public static boolean hasExactNonPredicate(Candidate item, List<DictionaryStore.Hit> hits) {
        if (!item.pos().isEmpty() && !Conjugator.supports(item.word(), predicatePos(item))) return true;
        for (DictionaryStore.Hit hit : hits) {
            Candidate candidate = hit.candidate();
            if (hit.exact() && candidate.variant() >= 0 && candidate.word().equals(item.word())
                    && !candidate.pos().isEmpty() && !Conjugator.supports(candidate.word(), predicatePos(candidate)))
                return true;
        }
        return false;
    }

    public static Set<Conjugator.Form> forms(Candidate item, List<DictionaryStore.Detail> details,
                                             Conjugator.Style style, boolean honorific) {
        Set<Conjugator.Form> forms = new LinkedHashSet<>();
        for (DictionaryStore.Detail detail : details)
            forms.addAll(Conjugator.forms(item.word(), detail.pos(), detail.forms(), style, honorific));
        if (!forms.isEmpty()) return forms;
        BuiltinPredicates.Entry entry = BuiltinPredicates.find(item.word());
        if (entry != null) {
            for (DictionaryStore.Detail detail : details)
                if (detail.pos().equals("접사") && !detail.forms().isEmpty())
                    forms.addAll(Conjugator.forms(item.word(), predicatePos(item), detail.forms(), style, honorific));
        }
        if (!forms.isEmpty()) return forms;
        List<String> attested = item.attestedForms();
        if (attested.isEmpty() && entry != null) attested = entry.forms();
        forms.addAll(Conjugator.forms(item.word(), predicatePos(item), attested, style, honorific));
        return forms;
    }

    public record FormChoice(Conjugator.Form form, boolean subjectHonorific) {}

    public static List<FormChoice> formChoices(Candidate item, List<DictionaryStore.Detail> details,
                                                Conjugator.Style style) {
        var plain = forms(item, details, style, false);
        var honorific = forms(item, details, style, true);
        var groups = new LinkedHashMap<String, List<FormChoice>>();
        for (var form : plain) {
            groups.computeIfAbsent(form.label(), label -> new ArrayList<>()).add(new FormChoice(form, false));
        }
        for (var form : honorific) {
            if (!plain.contains(form)) {
                groups.computeIfAbsent(form.label(), label -> new ArrayList<>()).add(new FormChoice(form, true));
            }
        }
        List<FormChoice> choices = new ArrayList<>();
        for (var group : groups.values()) choices.addAll(group);
        return choices;
    }

    public static boolean matchesPredicate(DictionaryStore.Hit hit, String surface) {
        Candidate candidate = hit.candidate();
        return Conjugator.supports(candidate.word(), candidate.pos())
                && ((hit.exact() && candidate.word().equals(surface))
                || hit.channels().stream().anyMatch(channel -> channel.channel().equals("INFLECTED")));
    }
}
