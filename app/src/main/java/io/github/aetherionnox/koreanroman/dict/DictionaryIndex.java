package io.github.aetherionnox.koreanroman.dict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Origin;
import io.github.aetherionnox.koreanroman.core.Romanizer;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

final class DictionaryIndex implements AutoCloseable {
    enum Source { RR2000, MOE1959, PINYIN, LOAN, HANJA, HANGUL }
    record Match(Candidate candidate, boolean exact, int score) {}
    record Key(Source source, String text) {}
    record Identity(long word, int variant) {}
    record Info(String name, int words) {}
    record Detail(String source, String rawOrigin, String language, String nativeStatus,
                  List<String> forms, List<DictionarySources.Sense> meanings) {}

    private static final int VERSION = 1;
    private static final int MAX_MATCHES = 32;
    private final SQLiteDatabase db;

    DictionaryIndex(File index) {
        db = SQLiteDatabase.openDatabase(index.getPath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
        if (db.getVersion() != VERSION) {
            db.close();
            throw new IllegalStateException("词典索引版本已更改，请重新建立索引");
        }
    }

    static int build(File index, File source, boolean zip, String name, Pinyin pinyin,
                     IntConsumer progress) throws IOException {
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(index, null)) {
            db.execSQL("PRAGMA temp_store=FILE");
            db.execSQL("PRAGMA cache_size=-8000");
            db.execSQL("CREATE TABLE metadata (name TEXT NOT NULL, words INTEGER NOT NULL)");
            db.execSQL("CREATE TABLE words (id INTEGER PRIMARY KEY, word TEXT NOT NULL, pos TEXT NOT NULL,"
                    + " homonym TEXT NOT NULL, target TEXT NOT NULL, language TEXT NOT NULL,"
                    + " definition TEXT NOT NULL, native_status TEXT NOT NULL, source_key TEXT NOT NULL,"
                    + " raw_origin TEXT NOT NULL, senses TEXT NOT NULL, forms TEXT NOT NULL)");
            db.execSQL("CREATE TABLE variants (entry INTEGER NOT NULL, variant INTEGER NOT NULL,"
                    + " segments TEXT NOT NULL, PRIMARY KEY(entry,variant)) WITHOUT ROWID");
            db.execSQL("CREATE TABLE lookup (kind INTEGER NOT NULL, key TEXT NOT NULL, weight INTEGER NOT NULL,"
                    + " entry INTEGER NOT NULL, variant INTEGER NOT NULL)");
            db.beginTransaction();
            try (SQLiteStatement words = db.compileStatement("INSERT INTO words VALUES (?,?,?,?,?,?,?,?,?,?,?,?)");
                 SQLiteStatement variants = db.compileStatement("INSERT INTO variants VALUES (?,?,?)");
                 SQLiteStatement keys = db.compileStatement("INSERT INTO lookup VALUES (?,?,?,?,?)")) {
                int[] count = {0};
                java.util.function.Consumer<DictionarySources.Word> onEntry = row -> {
                    int id = ++count[0];
                    putWord(row, id, pinyin, words, variants, keys);
                    if ((id & 511) == 0) progress.accept(id);
                };
                if (zip) DictionarySources.zip(source, onEntry);
                else DictionarySources.sqlite(source, onEntry);
                if (count[0] == 0) throw new IOException("词典为空");
                progress.accept(count[0]);
                db.execSQL("CREATE INDEX lookup_prefix ON lookup (kind,key,weight,entry,variant)");
                db.execSQL("INSERT INTO metadata VALUES (?,?)", new Object[]{name, count[0]});
                db.setVersion(VERSION);
                db.setTransactionSuccessful();
                return count[0];
            } finally {
                db.endTransaction();
            }
        }
    }

    private static void putWord(DictionarySources.Word row, int id, Pinyin pinyin,
                                SQLiteStatement words, SQLiteStatement variants, SQLiteStatement keys) {
        String surface = row.headword().trim().replace("^", " ").replace("-", "");
        if (surface.isEmpty()) surface = row.headword().trim();
        JSONArray senses = new JSONArray();
        String definition = "";
        for (DictionarySources.Sense sense : row.senses()) {
            if (definition.isEmpty()) definition = sense.definition();
            senses.put(new JSONArray().put(sense.number()).put(sense.definition()));
        }
        List<List<Origin.Segment>> origins = new ArrayList<>();
        for (String raw : row.origins()) {
            for (List<Origin.Segment> aligned : Origin.variants(surface, raw))
                if (!origins.contains(aligned)) origins.add(aligned);
        }
        if (origins.isEmpty()) origins.add(Collections.emptyList());
        String nativeStatus = row.nativeStatus();
        if (nativeStatus.isEmpty() && row.origins().contains(surface)) nativeStatus = "고유어";
        words.bindLong(1, id);
        bind(words, 2, surface, row.pos(), row.homonym(), row.target(), row.language(),
                definition, nativeStatus, row.key(), android.text.TextUtils.join("\n", row.origins()),
                senses.toString(), new JSONArray(row.forms()).toString());
        words.executeInsert();

        Map<Key, Integer> common = new LinkedHashMap<>();
        addHeadword(common, surface, 0);
        if (!row.variant().isEmpty() && !row.variant().equals(surface))
            addHeadword(common, row.variant(), 8);
        for (String pronunciation : row.pronunciations())
            addRoman(common, pronunciation.replace("ː", "").replace(":", ""), 10, Romanizer.Scheme.RR2000);
        for (int i = 0; i < origins.size(); i++) {
            List<Origin.Segment> pieces = origins.get(i);
            JSONArray wire = new JSONArray();
            for (Origin.Segment piece : pieces) wire.put(new JSONArray().put(piece.start())
                    .put(piece.end()).put(piece.kind().ordinal()).put(piece.spelling()));
            variants.bindLong(1, id);
            variants.bindLong(2, i);
            variants.bindString(3, wire.toString());
            variants.executeInsert();

            Map<Key, Integer> aliases = new LinkedHashMap<>(common);
            putOrigins(aliases, pinyin, pieces);
            for (Map.Entry<Key, Integer> alias : aliases.entrySet()) {
                keys.bindLong(1, alias.getKey().source.ordinal());
                keys.bindString(2, alias.getKey().text);
                keys.bindLong(3, alias.getValue());
                keys.bindLong(4, id);
                keys.bindLong(5, i);
                keys.executeInsert();
            }
        }
    }

    private static void bind(SQLiteStatement statement, int start, String... values) {
        for (int i = 0; i < values.length; i++) statement.bindString(start + i, values[i]);
    }

    private static void addHeadword(Map<Key, Integer> aliases, String word, int weight) {
        put(aliases, Source.HANGUL, Pinyin.koreanKey(word), weight);
        for (Romanizer.Scheme scheme : Romanizer.Scheme.values()) addRoman(aliases, word, weight, scheme);
    }

    private static void addRoman(Map<Key, Integer> aliases, String word, int weight, Romanizer.Scheme scheme) {
        Source kind = scheme == Romanizer.Scheme.RR2000 ? Source.RR2000 : Source.MOE1959;
        for (String roman : Romanizer.spellings(word, scheme)) put(aliases, kind, roman, weight++);
    }

    private static void putOrigins(Map<Key, Integer> aliases, Pinyin pinyin, List<Origin.Segment> pieces) {
        if (pieces.isEmpty()) return;
        List<List<String>> pinyinParts = new ArrayList<>();
        StringBuilder combinedHanja = new StringBuilder();
        StringBuilder fullSpelling = new StringBuilder();
        boolean hasHan = false;
        for (Origin.Segment piece : pieces) {
            String spelling = piece.spelling();
            fullSpelling.append(spelling);
            if (piece.kind() == Origin.Kind.LOAN) {
                String foreign = Pinyin.latinKey(spelling);
                put(aliases, Source.LOAN, foreign, pieces.size() == 1 ? 0 : 5);
                pinyinParts.add(Collections.singletonList(foreign));
                continue;
            }
            hasHan = true;
            combinedHanja.append(spelling);
            putHanja(aliases, pinyin, spelling, pieces.size() == 1 ? 0 : 5);
            List<String> readings = pinyin.readings(spelling);
            pinyinParts.add(readings);
            for (int i = 0; i < readings.size(); i++)
                put(aliases, Source.PINYIN, readings.get(i), i + (pieces.size() == 1 ? 0 : 5));
        }
        if (!hasHan || pieces.size() == 1) return;
        putHanja(aliases, pinyin, combinedHanja.toString(), 3);
        putHanja(aliases, pinyin, fullSpelling.toString(), 0);
        List<String> combinations = new ArrayList<>();
        combinations.add("");
        for (List<String> part : pinyinParts) {
            List<String> merged = new ArrayList<>();
            for (String suffix : part) {
                for (String prefix : combinations) {
                    if (merged.size() >= 32) break;
                    merged.add(prefix + suffix);
                }
                if (merged.size() >= 32) break;
            }
            combinations = merged;
        }
        for (int i = 0; i < combinations.size(); i++) put(aliases, Source.PINYIN, combinations.get(i), i);
    }

    private static void putHanja(Map<Key, Integer> aliases, Pinyin pinyin, String origin, int weight) {
        for (String form : pinyin.hanjaKeys(origin)) put(aliases, Source.HANJA, Pinyin.koreanKey(form), weight++);
    }

    private static void put(Map<Key, Integer> aliases, Source source, String key, int weight) {
        if (!key.isEmpty() && key.length() <= 160) aliases.merge(new Key(source, key), weight, Math::min);
    }

    Info info() {
        try (Cursor c = db.rawQuery("SELECT name,words FROM metadata", null)) {
            if (!c.moveToFirst()) throw new IllegalStateException("词典索引缺少状态");
            return new Info(c.getString(0), c.getInt(1));
        }
    }

    List<Match> search(String raw, Romanizer.Scheme scheme, boolean korean, boolean pinyin, boolean loan,
                       boolean exactOnly) {
        Map<Identity, Match> results = new LinkedHashMap<>();
        String roman = Pinyin.latinKey(raw);
        if (korean && !roman.isEmpty()) {
            find(results, scheme == Romanizer.Scheme.RR2000 ? Source.RR2000 : Source.MOE1959, roman, 0, exactOnly);
            if (raw.codePoints().anyMatch(c -> c >= 0xAC00 && c <= 0xD7A3))
                find(results, Source.HANGUL, Pinyin.koreanKey(raw), 0, exactOnly);
        }
        if (pinyin) {
            if (raw.codePoints().anyMatch(Origin::isHanja))
                find(results, Source.HANJA, Pinyin.koreanKey(raw), 0, exactOnly);
            else find(results, Source.PINYIN, Pinyin.key(raw), 2, exactOnly);
        }
        if (loan) find(results, Source.LOAN, roman, 3, exactOnly);
        List<Match> sorted = new ArrayList<>(results.values());
        sorted.sort(Comparator.comparingInt(Match::score));
        return sorted.size() <= MAX_MATCHES ? sorted : new ArrayList<>(sorted.subList(0, MAX_MATCHES));
    }

    private void find(Map<Identity, Match> out, Source source, String key, int priority, boolean exactOnly) {
        if (key.isEmpty()) return;
        query(out, source, key, priority, true);
        if (!exactOnly) query(out, source, key, priority, false);
    }

    private void query(Map<Identity, Match> out, Source source, String key, int priority, boolean exact) {
        String sql = "SELECT v.entry,v.variant,w.word,w.pos,w.homonym,w.target,w.language,"
                + "w.definition,w.native_status,v.segments,k.weight FROM (SELECT entry,variant,weight"
                + " FROM lookup WHERE kind=? AND " + (exact ? "key=?" : "key>? AND key<?")
                + " ORDER BY key,weight,entry,variant LIMIT 24) k JOIN words w ON w.id=k.entry"
                + " JOIN variants v ON v.entry=k.entry AND v.variant=k.variant";
        int last = key.codePointBefore(key.length());
        String upper = key.substring(0, key.length() - Character.charCount(last))
                + new String(Character.toChars(last + 1));
        String kind = Integer.toString(source.ordinal());
        String[] args = exact ? new String[]{kind, key} : new String[]{kind, key, upper};
        try (Cursor c = db.rawQuery(sql, args)) {
            while (c.moveToNext()) {
                Identity identity = new Identity(c.getLong(0), c.getInt(1));
                int count = out.size();
                int score = (exact ? 0 : 10000) + c.getInt(10) * 100 + priority * 10;
                Match existing = out.get(identity);
                if (existing != null && existing.score <= score) continue;
                List<Origin.Segment> segments = decodeSegments(c.getString(9));
                Candidate candidate = new Candidate(identity.word, identity.variant, c.getString(2),
                        c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7),
                        c.getString(8), segments);
                out.put(identity, new Match(candidate, exact, score + Math.min(9, count)));
            }
        }
    }

    private static List<Origin.Segment> decodeSegments(String json) {
        List<Origin.Segment> segments = new ArrayList<>();
        try {
            JSONArray items = new JSONArray(json);
            for (int i = 0; i < items.length(); i++) {
                JSONArray piece = items.getJSONArray(i);
                segments.add(new Origin.Segment(piece.getInt(0), piece.getInt(1),
                        Origin.Kind.values()[piece.getInt(2)], piece.getString(3)));
            }
        } catch (JSONException e) {
            throw new IllegalStateException("词典索引的词源数据损坏", e);
        }
        return segments;
    }

    Detail detail(long id) {
        try (Cursor c = db.rawQuery("SELECT source_key,raw_origin,language,native_status,forms,senses FROM words WHERE id=?",
                new String[]{Long.toString(id)})) {
            if (!c.moveToFirst()) return null;
            List<String> forms = new ArrayList<>();
            List<DictionarySources.Sense> senses = new ArrayList<>();
            JSONArray formJson = new JSONArray(c.getString(4));
            for (int i = 0; i < formJson.length(); i++) forms.add(formJson.getString(i));
            JSONArray senseJson = new JSONArray(c.getString(5));
            for (int i = 0; i < senseJson.length(); i++) {
                JSONArray sense = senseJson.getJSONArray(i);
                senses.add(new DictionarySources.Sense(sense.getString(0), sense.getString(1)));
            }
            return new Detail(c.getString(0), c.getString(1), c.getString(2), c.getString(3), forms, senses);
        } catch (JSONException e) {
            throw new IllegalStateException("词典索引的词条数据损坏", e);
        }
    }

    @Override public void close() { db.close(); }
}
