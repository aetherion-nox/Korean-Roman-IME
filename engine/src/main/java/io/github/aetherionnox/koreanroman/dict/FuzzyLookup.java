package io.github.aetherionnox.koreanroman.dict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.os.CancellationSignal;

import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.FuzzyRules;
import io.github.aetherionnox.koreanroman.core.Romanizer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.aetherionnox.koreanroman.dict.DictionaryIndex.Source.*;

final class FuzzyLookup {
    private static final int MAX_KEYS = 256;
    static final int MAX_KEYS_PER_NEEDLE = 12;
    static final int MAX_NEEDLES_PER_CHANNEL = 48;
    private static final int MAX_ENGLISH_KEYS = 384;
    private static final int MAX_ENGLISH_PROBES = 16;
    private static final String LIMITING_JOIN = " FROM spelling_grams JOIN spelling_keys s ON s.id=spelling_grams.docid"
            + " WHERE spelling_grams MATCH ? AND s.kind=?";
    record Probe(DictionaryIndex.Key key, int tier, int position) {}

    private FuzzyLookup() {}

    static boolean available(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery("SELECT 1 FROM sqlite_master WHERE name='spelling_grams' AND type='table'", null)) {
            return c.moveToFirst();
        }
    }

    // Each checkpoint commits the FTS postings and its cursor together. An interrupted
    // build can open the same database for normal lookup and continue from this cursor.
    private static final int BUILD_PAGE = 4096;

    static void prepare(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE spelling_build (kind INTEGER NOT NULL, last_key TEXT NOT NULL,"
                + " processed INTEGER NOT NULL)");
        db.execSQL("INSERT INTO spelling_build VALUES (0,'',0)");
    }

    static boolean pending(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery("SELECT 1 FROM sqlite_master WHERE name='spelling_build' AND type='table'", null)) {
            if (!c.moveToFirst()) return false;
        }
        return android.database.DatabaseUtils.longForQuery(db, "SELECT count(*) FROM spelling_build", null) > 0;
    }

    static void build(SQLiteDatabase db, Pinyin pinyin, DictionaryIndex.Progress progress) {
        int kind;
        String last;
        int seen;
        try (Cursor c = db.rawQuery("SELECT kind,last_key,processed FROM spelling_build", null)) {
            if (!c.moveToFirst()) return;
            kind = c.getInt(0);
            last = c.getString(1);
            seen = c.getInt(2);
        }
        progress.update("统计待索引的拼写", seen, -1);
        long total = android.database.DatabaseUtils.longForQuery(db,
                "SELECT count(*) FROM (SELECT DISTINCT kind,key FROM lookup WHERE kind<" + PINYIN_PREVIEW.ordinal() + ")", null);
        db.execSQL("CREATE TABLE IF NOT EXISTS spelling_keys"
                + " (id INTEGER PRIMARY KEY, kind INTEGER NOT NULL, key TEXT NOT NULL)");
        db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS spelling_grams USING fts4(grams,content='',matchinfo=fts3)");
        try (SQLiteStatement put = db.compileStatement("INSERT INTO spelling_keys VALUES (?,?,?)");
             SQLiteStatement index = db.compileStatement("INSERT INTO spelling_grams(docid,grams) VALUES (?,?)")) {
            while (kind < PINYIN_PREVIEW.ordinal()) {
                progress.update("建立模糊检索索引", seen,
                        (int) Math.min(99, seen * 100L / Math.max(1, total)));
                db.beginTransactionNonExclusive();
                try {
                    int size = 0;
                    String primary = kind == HANJA.ordinal() && pinyin != null
                            ? ", EXISTS(SELECT 1 FROM lookup original WHERE original.kind=" + HANJA.ordinal() + " AND original.key=k.key AND original.weight=0)"
                            : ", 0";
                    try (Cursor keys = db.rawQuery("SELECT DISTINCT k.key" + primary
                            + " FROM lookup k WHERE k.kind=? AND k.key>?"
                            + " ORDER BY k.key LIMIT " + BUILD_PAGE, new String[]{Integer.toString(kind), last})) {
                        while (keys.moveToNext()) {
                            last = keys.getString(0);
                            size++;
                            indexKey(put, index, ++seen, kind, last, keys.getInt(1) == 1 ? pinyin : null);
                        }
                    }
                    if (size < BUILD_PAGE) {
                        kind++;
                        last = "";
                    }
                    db.execSQL("UPDATE spelling_build SET kind=?, last_key=?, processed=?",
                            new Object[]{kind, last, seen});
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            }
        }
        db.execSQL("DELETE FROM spelling_build");
        progress.update("建立模糊检索索引", seen, 100);
    }

    static void prepareCustom(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS spelling_keys (id INTEGER PRIMARY KEY,"
                + " kind INTEGER NOT NULL, key TEXT NOT NULL, UNIQUE(kind,key))");
        // Keep content for DELETE support. The main dictionary only appends postings.
        db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS spelling_grams USING fts4(grams,matchinfo=fts3)");
        db.execSQL("DELETE FROM spelling_build");
    }

    static void removeCustomKeyIfUnused(SQLiteDatabase db, int kind, String key) {
        try (Cursor c = db.rawQuery("SELECT s.id FROM spelling_keys s WHERE s.kind=? AND s.key=?"
                        + " AND NOT EXISTS (SELECT 1 FROM lookup k WHERE k.kind=s.kind AND k.key=s.key)",
                new String[]{Integer.toString(kind), key})) {
            if (!c.moveToFirst()) return;
            long id = c.getLong(0);
            db.execSQL("DELETE FROM spelling_grams WHERE docid=?", new Object[]{id});
            db.execSQL("DELETE FROM spelling_keys WHERE id=?", new Object[]{id});
        }
    }

    static void addCustomKeys(SQLiteDatabase db, int entry) {
        try (Cursor c = db.rawQuery("SELECT DISTINCT k.kind,k.key FROM lookup k WHERE k.entry=?"
                        + " AND NOT EXISTS (SELECT 1 FROM spelling_keys s WHERE s.kind=k.kind AND s.key=k.key)",
                     new String[]{Integer.toString(entry)});
             SQLiteStatement put = db.compileStatement("INSERT INTO spelling_keys VALUES (NULL,?,?)");
             SQLiteStatement index = db.compileStatement("INSERT INTO spelling_grams(docid,grams) VALUES (?,?)")) {
            while (c.moveToNext()) {
                int kind = c.getInt(0);
                String key = c.getString(1);
                String grams = grams(kind, key);
                if (grams.isEmpty()) continue;
                put.bindLong(1, kind);
                put.bindString(2, key);
                index.bindLong(1, put.executeInsert());
                index.bindString(2, grams);
                index.execute();
            }
        }
    }

    static String sharedPinyinTerms(String text) {
        if (text.length() == 1) return gram(PINYIN.ordinal(), text);
        Set<String> tokens = new LinkedHashSet<>();
        addPinyinBigrams(tokens, text);
        return android.text.TextUtils.join(" ", tokens);
    }

    private static void addPinyinBigrams(Set<String> tokens, String text) {
        for (int i = 1; i < text.length(); i++) tokens.add(gram(PINYIN.ordinal(), text.substring(i - 1, i + 1)));
    }

    private static void indexKey(SQLiteStatement put, SQLiteStatement index, long id, int kind, String key, Pinyin pinyin) {
        Set<String> tokens = new LinkedHashSet<>();
        collectGrams(tokens, kind, key);
        if (kind == HANJA.ordinal() && pinyin != null) {
            for (String spelling : pinyin.scopedReadings(key)) {
                addPinyinBigrams(tokens, spelling);
                for (int i = 0; i < spelling.length(); i++)
                    tokens.add(gram(PINYIN.ordinal(), spelling.substring(i, i + 1)));
            }
        }
        String grams = android.text.TextUtils.join(" ", tokens);
        if (grams.isEmpty()) return;
        put.bindLong(1, id);
        put.bindLong(2, kind);
        put.bindString(3, key);
        put.execute();
        index.bindLong(1, id);
        index.bindString(2, grams);
        index.execute();
    }

    private static String grams(int kind, String key) {
        Set<String> grams = new LinkedHashSet<>();
        collectGrams(grams, kind, key);
        return android.text.TextUtils.join(" ", grams);
    }

    private static void collectGrams(Set<String> grams, int kind, String key) {
        for (int size = 2; size <= 3; size++) {
            for (int i = 0; i + size <= key.length(); i++)
                grams.add(gram(kind, key.substring(i, i + size)));
        }
        if (kind == LOAN.ordinal()) {
            String sound = FuzzyRules.englishSound(key.replace("\uE000", ""), FuzzyConfig.DEFAULT);
            if (!sound.isEmpty()) grams.add("sound" + sound);
        }
    }

    static String gram(int kind, String value) {
        // Hash collisions only add possible rows. Every row is verified against the actual spelling.
        return "k" + kind + "g" + value.length() + "x" + Integer.toUnsignedString(value.hashCode(), 36);
    }

    static String containsTerms(int kind, String key) {
        if (key.length() < 2) return "";
        if (key.length() < 4) return gram(kind, key);
        int start = (key.length() - 3) / 2;
        String first = gram(kind, key.substring(0, 3));
        String middle = gram(kind, key.substring(start, start + 3));
        String last = gram(kind, key.substring(key.length() - 3));
        return first + (middle.equals(first) || middle.equals(last) ? "" : " " + middle)
                + (last.equals(first) ? "" : " " + last);
    }

    static List<Probe> probes(SQLiteDatabase db, boolean hasIndex, String raw, Romanizer.Scheme scheme,
                              boolean roman, boolean pinyin, boolean loan, FuzzyConfig options,
                              CancellationSignal signal, PinyinFilter filter, RomanPostings aliases) {
        if (!options.enabled(FuzzyConfig.MASTER)) return Collections.emptyList();
        Map<DictionaryIndex.Key, Probe> found = new LinkedHashMap<>();
        if (pinyin && options.enabled(FuzzyConfig.PINYIN))
            variants(db, hasIndex, PINYIN, FuzzyRules.pinyin(Pinyin.key(raw), options), signal, found, filter, aliases);
        if (roman && options.enabled(FuzzyConfig.KOREAN)) {
            String key = FuzzyRules.koreanKey(raw);
            DictionaryIndex.Source active = scheme == Romanizer.Scheme.RR2000 ? RR2000 : MOE1959;
            DictionaryIndex.Source alternate = active == RR2000 ? MOE1959 : RR2000;
            variants(db, hasIndex, active, FuzzyRules.korean(key, scheme, options), signal, found, null, aliases);
            variants(db, hasIndex, alternate, FuzzyRules.korean(key, scheme == Romanizer.Scheme.RR2000
                    ? Romanizer.Scheme.MOE1959 : Romanizer.Scheme.RR2000, options), signal, found, null, aliases);
        }
        if (loan && options.enabled(FuzzyConfig.ENGLISH))
            english(db, hasIndex, Pinyin.latinKey(raw), options, signal, found, aliases);
        return new ArrayList<>(found.values());
    }

    private static void variants(SQLiteDatabase db, boolean hasIndex, DictionaryIndex.Source source,
                                 List<FuzzyRules.Needle> needles, CancellationSignal signal,
                                 Map<DictionaryIndex.Key, Probe> found, PinyinFilter filter, RomanPostings aliases) {
        Map<DictionaryIndex.Key, Probe> channel = new LinkedHashMap<>();
        int count = 0;
        String kind = Integer.toString(source.ordinal());
        for (FuzzyRules.Needle needle : needles) {
            if (count++ >= MAX_NEEDLES_PER_CHANNEL || channel.size() >= MAX_KEYS) break;
            if (signal != null) signal.throwIfCanceled();
            if (filter != null && !filter.possible(needle, true)) continue;
            if (aliases != null && aliases.variants(source.ordinal(), needle, hasIndex, MAX_KEYS_PER_NEEDLE,
                    signal, spelling -> propose(channel, source, spelling, needle))) continue;
            String typed = needle.text();
            String upper = typed.substring(0, typed.length() - 1) + (char) (typed.charAt(typed.length() - 1) + 1);
            try (Cursor c = db.rawQuery("SELECT DISTINCT key FROM lookup WHERE kind=? AND key>=? AND key<?"
                    + " ORDER BY key LIMIT " + MAX_KEYS_PER_NEEDLE, new String[]{kind, typed, upper}, signal)) {
                while (c.moveToNext()) propose(channel, source, c.getString(0), needle);
            }
            if (!hasIndex || needle.unfinished()) continue;
            String terms = containsTerms(source.ordinal(), typed);
            if (terms.isEmpty()) continue;
            try (Cursor c = db.rawQuery("SELECT s.key" + LIMITING_JOIN
                    + " AND instr(s.key,?)>1 LIMIT " + MAX_KEYS_PER_NEEDLE,
                    new String[]{terms, kind, typed}, signal)) {
                while (c.moveToNext()) propose(channel, source, c.getString(0), needle);
            }
        }
        channel.values().forEach(p -> keep(found, p));
    }

    private static void propose(Map<DictionaryIndex.Key, Probe> out, DictionaryIndex.Source source,
                                String spelling, FuzzyRules.Needle needle) {
        int offset = spelling.indexOf(needle.text());
        if (offset < 0) return;
        int position = offset == 0
                ? spelling.equals(needle.text()) && !needle.unfinished() ? 0 : 1
                : offset + needle.text().length() == spelling.length() ? 3 : 2;
        if (needle.unfinished() && offset > 0) return;
        keep(out, new Probe(new DictionaryIndex.Key(source, spelling), needle.edits(), position));
    }

    private static void english(SQLiteDatabase db, boolean hasIndex, String input, FuzzyConfig options,
                                CancellationSignal signal, Map<DictionaryIndex.Key, Probe> out, RomanPostings aliases) {
        if (!FuzzyRules.asciiWord(input) || input.length() > 48) return;
        String kind = Integer.toString(LOAN.ordinal());
        Set<String> spellings = new LinkedHashSet<>();
        int max = options.strength.distance(input.length());
        if (max > 0 && options.enabled(FuzzyConfig.SPELL)) {
            Set<String> terms = new LinkedHashSet<>();
            for (int size = 3; size >= 2; size--) {
                for (int i = 0; i + size <= input.length(); i++)
                    terms.add(input.substring(i, i + size));
            }
            Set<String> shortEdits = FuzzyRules.shortEnglishEdits(input, options);
            if (!shortEdits.isEmpty() && (aliases == null || !aliases.englishEdits(shortEdits, spellings, signal))) {
                List<String> args = new ArrayList<>();
                args.add(kind);
                args.addAll(shortEdits);
                try (Cursor c = db.rawQuery("SELECT DISTINCT key FROM lookup WHERE kind=? AND key IN ("
                        + android.text.TextUtils.join(",", Collections.nCopies(shortEdits.size(), "?"))
                        + ") ORDER BY key LIMIT 96", args.toArray(new String[0]), signal)) {
                    while (c.moveToNext()) spellings.add(c.getString(0));
                }
            }
            int probed = 0;
            for (String term : terms) {
                if (!hasIndex) break;
                if (probed++ >= MAX_ENGLISH_PROBES || spellings.size() >= MAX_ENGLISH_KEYS) break;
                if (aliases != null && aliases.englishGram(term, input.length()-max, spellings, signal)) continue;
                try (Cursor c = db.rawQuery("SELECT s.key" + LIMITING_JOIN
                        + " AND length(trim(s.key,?))>=CAST(? AS INTEGER) LIMIT 24",
                        new String[]{gram(LOAN.ordinal(), term), kind, "\uE000", Integer.toString(input.length() - max)}, signal)) {
                    while (c.moveToNext()) spellings.add(c.getString(0));
                }
            }
            for (String spelling : spellings) {
                if (signal != null) signal.throwIfCanceled();
                FuzzyRules.Edit edit = FuzzyRules.englishEdit(input, spelling.replace("\uE000", ""), options);
                if (edit.distance() >= 1 && edit.distance() <= max)
                    keep(out, new Probe(new DictionaryIndex.Key(LOAN, spelling), edit.distance(),
                            loanPosition(spelling, edit.prefix())));
            }
        }

        if (!hasIndex || !options.enabled(FuzzyConfig.SOUND)) return;
        String sound = FuzzyRules.englishSound(input, options);
        String broad = FuzzyRules.englishSound(input, FuzzyConfig.DEFAULT);
        if (sound.length() < 2 || broad.isEmpty()) return;
        try (Cursor c = db.rawQuery("SELECT s.key" + LIMITING_JOIN + " LIMIT 96",
                new String[]{"sound" + broad, kind}, signal)) {
            while (c.moveToNext()) {
                String spelling = c.getString(0);
                if (sound.equals(FuzzyRules.englishSound(spelling.replace("\uE000", ""), options)))
                    keep(out, new Probe(new DictionaryIndex.Key(LOAN, spelling), 4, loanPosition(spelling, false)));
            }
        }
    }

    private static int loanPosition(String spelling, boolean prefix) {
        boolean before = spelling.startsWith("\uE000");
        boolean after = spelling.endsWith("\uE000");
        if (before) return prefix || after ? 2 : 3;
        return prefix || after ? 1 : 0;
    }

    private static void keep(Map<DictionaryIndex.Key, Probe> out, Probe probe) {
        out.merge(probe.key(), probe, (a, b) -> a.tier() < b.tier()
                || a.tier() == b.tier() && a.position() <= b.position() ? a : b);
    }
}
