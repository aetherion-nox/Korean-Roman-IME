package io.github.aetherionnox.koreanroman.dict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.Origin;
import io.github.aetherionnox.koreanroman.core.PhraseComponents;
import io.github.aetherionnox.koreanroman.core.Romanizer;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;


final class DictionaryIndex implements AutoCloseable {
    enum Source { RR2000, MOE1959, PINYIN, LOAN, HANJA, HANGUL }
    record Match(Candidate candidate, boolean exact, int score, boolean preferred) {
        Match(Candidate candidate, boolean exact, int score) { this(candidate, exact, score, false); }
        Match prefer() { return new Match(candidate, exact, score, true); }
    }
    record Key(Source source, String text) {}
    record Identity(long word, int variant) {}
    private record Appearance(String word, List<Origin.Segment> segments) {}
    private record HanjaHeadword(Identity id, Match match, String spelling) {}
    record Info(String name, int words) {}
    record Detail(String source, String rawOrigin, String language, String nativeStatus,
                  String pos, String homonym, String target,
                  List<String> forms, List<DictionarySources.Sense> meanings) {}

    private static final int VERSION = 1;
    private static final int MAX_MATCHES = 32;
    private static final int PREFIX_SCORE = 10_000;
    private final SQLiteDatabase db;
    private final boolean hasComponents;

    DictionaryIndex(File index) {
        db = SQLiteDatabase.openDatabase(index.getPath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
        if (db.getVersion() != VERSION) {
            db.close();
            throw new IllegalStateException("词典索引版本已更改，请重新建立索引");
        }
        try (Cursor table = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='components'", null)) {
            hasComponents = table.moveToFirst();
        }
    }

    interface Progress { void update(String phase, int rows, int percent); }

    static int build(File index, File source, boolean zip, String name, Pinyin pinyin,
                     Progress progress) throws IOException {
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
            db.execSQL("CREATE TABLE components (entry INTEGER NOT NULL, part INTEGER NOT NULL,"
                    + " word TEXT NOT NULL, segments TEXT NOT NULL, evidence TEXT NOT NULL)");
            db.execSQL("CREATE TABLE lookup (kind INTEGER NOT NULL, key TEXT NOT NULL, weight INTEGER NOT NULL,"
                    + " entry INTEGER NOT NULL, variant INTEGER NOT NULL)");
            db.beginTransaction();
            try (SQLiteStatement words = db.compileStatement("INSERT INTO words VALUES (?,?,?,?,?,?,?,?,?,?,?,?)");
                 SQLiteStatement variants = db.compileStatement("INSERT INTO variants VALUES (?,?,?)");
                 LookupBatch keys = new LookupBatch(db);
                 SQLiteStatement components = db.compileStatement("INSERT INTO components VALUES (?,?,?,?,?)")) {
                int[] count = {0};
                long[] work = {0, 0};
                progress.update("处理词条", 0, 0);
                java.util.function.Consumer<DictionarySources.Word> onEntry = row -> {
                    int id = ++count[0];
                    putWord(row, id, pinyin, words, variants, keys);
                    putComponents(row, id, components);
                    if ((id & 255) == 0) {
                        long done = zip ? work[0] : id;
                        int percent = work[1] > 0 ? (int) Math.min(98, (double) done / work[1] * 98) : 0;
                        progress.update("处理词条", id, percent);
                    }
                };
                if (zip) DictionarySources.zip(source, onEntry, (done, total) -> {
                    work[0] = done;
                    work[1] = total;
                });
                else DictionarySources.sqlite(source, onEntry, total -> work[1] = total);
                keys.flush();
                if (count[0] == 0) throw new IOException("词典为空");
                progress.update("建立查询索引", count[0], 99);
                db.execSQL("CREATE INDEX component_word ON components (word,entry,part)");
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
                                SQLiteStatement words, SQLiteStatement variants, LookupBatch keys) {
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

            Map<Key, Integer> aliases = origins.size() == 1 ? common : new LinkedHashMap<>(common);
            putOrigins(aliases, pinyin, pieces);
            for (Map.Entry<Key, Integer> alias : aliases.entrySet()) {
                keys.add(alias.getKey(), alias.getValue(), id, i);
            }
        }
    }

    private static final class LookupBatch implements AutoCloseable {
        private static final int ROWS = 100;
        private final SQLiteStatement batch, single;
        private final Key[] tailKeys = new Key[ROWS];
        private final int[][] tailValues = new int[ROWS][3];
        private int pending;

        LookupBatch(SQLiteDatabase db) {
            String slots = android.text.TextUtils.join(",", Collections.nCopies(ROWS, "(?,?,?,?,?)"));
            batch = db.compileStatement("INSERT INTO lookup VALUES " + slots);
            single = db.compileStatement("INSERT INTO lookup VALUES (?,?,?,?,?)");
        }

        void add(Key key, int weight, int id, int variant) {
            tailKeys[pending] = key;
            int[] values = tailValues[pending];
            values[0] = weight;
            values[1] = id;
            values[2] = variant;
            int start = pending++ * 5 + 1;
            batch.bindLong(start, key.source.ordinal());
            batch.bindString(start + 1, key.text);
            batch.bindLong(start + 2, weight);
            batch.bindLong(start + 3, id);
            batch.bindLong(start + 4, variant);
            if (pending == ROWS) {
                batch.execute();
                pending = 0;
            }
        }

        void flush() {
            for (int i = 0; i < pending; i++) {
                single.bindLong(1, tailKeys[i].source.ordinal());
                single.bindString(2, tailKeys[i].text);
                for (int field = 0; field < 3; field++) single.bindLong(field + 3, tailValues[i][field]);
                single.execute();
            }
            pending = 0;
        }

        @Override public void close() {
            batch.close();
            single.close();
        }
    }

    private static void putComponents(DictionarySources.Word row, int id, SQLiteStatement insert) {
        String title = row.headword();
        if (title.length() > 22 || title.chars().allMatch(io.github.aetherionnox.koreanroman.core.Hangul::isSyllable)) return;
        int part = 0;
        for (String origin : row.origins()) {
            for (PhraseComponents.Component component : PhraseComponents.extract(row.headword(), origin)) {
                if (component.segments().isEmpty()) continue;
                JSONArray wire = new JSONArray();
                for (Origin.Segment piece : component.segments()) wire.put(new JSONArray().put(piece.start())
                        .put(piece.end()).put(piece.kind().ordinal()).put(piece.spelling()));
                insert.bindLong(1, id);
                insert.bindLong(2, ++part);
                insert.bindString(3, component.word());
                insert.bindString(4, wire.toString());
                insert.bindString(5, row.headword().replace('^', ' ') + " (" + origin + ")");
                insert.executeInsert();
            }
        }
    }

    private static void bind(SQLiteStatement statement, int start, String... values) {
        for (int i = 0; i < values.length; i++) statement.bindString(start + i, values[i]);
    }

    private static void addHeadword(Map<Key, Integer> aliases, String word, int weight) {
        put(aliases, Source.HANGUL, Pinyin.koreanKey(word), weight);
        addRoman(aliases, word, weight, Romanizer.Scheme.MOE1959);
        addRoman(aliases, word, weight, Romanizer.Scheme.RR2000);
    }

    private static void addRoman(Map<Key, Integer> aliases, String word, int weight, Romanizer.Scheme scheme) {
        Source kind = scheme == Romanizer.Scheme.RR2000 ? Source.RR2000 : Source.MOE1959;
        for (String roman : Romanizer.spellings(word, scheme)) put(aliases, kind, roman, weight++);
    }

    private static void putOrigins(Map<Key, Integer> aliases, Pinyin pinyin, List<Origin.Segment> pieces) {
        if (pieces.isEmpty()) return;
        if (pieces.size() == 1) {
            Origin.Segment piece = pieces.get(0);
            if (piece.kind() == Origin.Kind.LOAN) {
                put(aliases, Source.LOAN, Pinyin.latinKey(piece.spelling()), 0);
            } else {
                putHanja(aliases, pinyin, piece.spelling(), 0);
                putPinyin(aliases, pinyin.readings(piece.spelling()), 0);
            }
            return;
        }
        List<List<String>> pinyinParts = new ArrayList<>();
        StringBuilder combinedHanja = new StringBuilder();
        StringBuilder fullSpelling = new StringBuilder();
        boolean hasHan = false;
        for (Origin.Segment piece : pieces) {
            String spelling = piece.spelling();
            fullSpelling.append(spelling);
            if (piece.kind() == Origin.Kind.LOAN) {
                String foreign = Pinyin.latinKey(spelling);
                put(aliases, Source.LOAN, foreign, 5);
                pinyinParts.add(Collections.singletonList(foreign));
                continue;
            }
            hasHan = true;
            combinedHanja.append(spelling);
            putHanja(aliases, pinyin, spelling, 5);
            List<String> readings = pinyin.readings(spelling);
            pinyinParts.add(readings);
            putPinyin(aliases, readings, 5);
        }
        if (!hasHan) return;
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

    private static void putPinyin(Map<Key, Integer> aliases, List<String> readings, int weight) {
        for (String reading : readings) put(aliases, Source.PINYIN, reading, weight++);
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
        if (korean) {
            String composed = raw.codePoints().anyMatch(c -> c >= 0xAC00 && c <= 0xD7A3)
                    ? raw : Romanizer.compose(raw, scheme);
            if (!composed.isEmpty()) findComponents(results, composed);
        }
        Map<Identity, Match> preferred = Collections.emptyMap();
        if (pinyin) {
            boolean hanja = raw.codePoints().anyMatch(Origin::isHanja);
            preferred = findOrigins(results, hanja ? Source.HANJA : Source.PINYIN,
                    hanja ? Pinyin.koreanKey(raw) : Pinyin.key(raw), exactOnly);
        }
        if (loan) find(results, Source.LOAN, roman, 3, exactOnly);
        preferred.keySet().forEach(results::remove);
        List<Match> sorted = new ArrayList<>(results.values());
        sorted.sort(Comparator.comparingInt(Match::score));
        sorted.addAll(0, preferred.values());
        Map<Appearance, Match> unique = new LinkedHashMap<>();
        for (Match match : sorted) {
            Candidate candidate = match.candidate();
            unique.merge(new Appearance(candidate.word(), candidate.segments()), match, (first, next) -> {
                Candidate a = first.candidate(), b = next.candidate();
                Candidate representative = !Conjugator.supports(a.word(), a.pos())
                        && Conjugator.supports(b.word(), b.pos()) ? b : a;
                return new Match(representative, first.exact() || next.exact(), first.score(), first.preferred());
            });
        }
        List<Match> visible = new ArrayList<>(unique.values());
        return visible.size() <= MAX_MATCHES ? visible : new ArrayList<>(visible.subList(0, MAX_MATCHES));
    }

    private Map<Identity, Match> findOrigins(Map<Identity, Match> results, Source source,
                                             String key, boolean exactOnly) {
        if (key.isEmpty()) return Collections.emptyMap();
        int priority = source == Source.HANJA ? 0 : 2;
        Map<Identity, Match> exact = new LinkedHashMap<>();
        query(exact, source, key, priority, true);
        exact.forEach((id, match) -> results.merge(id, match,
                (old, item) -> old.score() <= item.score() ? old : item));
        if (!exactOnly) query(results, source, key, priority, false);

        List<HanjaHeadword> headwords = new ArrayList<>();
        exact.forEach((id, item) -> {
            String spelling = Pinyin.koreanKey(item.candidate().origin());
            if (!spelling.isEmpty() && spelling.codePoints().allMatch(Origin::isHanja))
                headwords.add(new HanjaHeadword(id, item, spelling));
        });
        if (headwords.isEmpty()) return Collections.emptyMap();
        headwords.sort(Comparator.comparingInt((HanjaHeadword word) -> charCount(word.spelling()))
                .thenComparingInt(word -> word.match().score()));

        Map<Identity, Match> ordered = new LinkedHashMap<>();
        for (HanjaHeadword word : headwords) ordered.put(word.id(), word.match().prefer());
        if (exactOnly) return ordered;

        Set<String> grouped = new LinkedHashSet<>();
        for (HanjaHeadword word : headwords) {
            if (!grouped.add(word.spelling())) continue;
            Map<Identity, Match> phrases = new LinkedHashMap<>();
            query(phrases, Source.HANJA, word.spelling(), priority, false);
            // A mixed word may have indexed only its opening Hanja segment as an exact key.
            exact.forEach(phrases::putIfAbsent);
            List<Map.Entry<Identity, Match>> related = new ArrayList<>(phrases.entrySet());
            related.removeIf(entry -> {
                String origin = Pinyin.koreanKey(entry.getValue().candidate().origin());
                return origin.length() <= word.spelling().length() || !origin.startsWith(word.spelling());
            });
            related.sort(Comparator.comparingInt((Map.Entry<Identity, Match> entry) ->
                            charCount(Pinyin.koreanKey(entry.getValue().candidate().word())))
                    .thenComparingInt(entry -> entry.getValue().score()));
            for (Map.Entry<Identity, Match> phrase : related) {
                Match old = results.get(phrase.getKey());
                Match hit = phrase.getValue();
                ordered.putIfAbsent(phrase.getKey(), new Match(hit.candidate(),
                        hit.exact() || (old != null && old.exact()), hit.score(), true));
            }
        }
        return ordered;
    }

    private static int charCount(String text) {
        return text.codePointCount(0, text.length());
    }

    private void findComponents(Map<Identity, Match> out, String word) {
        // Existing indices remain readable until the user elects to rebuild them.
        if (!hasComponents) return;
        String key = Pinyin.koreanKey(word);
        try (Cursor existing = db.rawQuery("SELECT 1 FROM lookup WHERE kind=? AND key=? LIMIT 1",
                new String[]{Integer.toString(Source.HANGUL.ordinal()), key})) {
            if (existing.moveToFirst()) return;
        }
        try (Cursor c = db.rawQuery("SELECT c.entry,c.part,c.word,c.segments,c.evidence,w.homonym,"
                + "w.target,w.language,w.definition,w.native_status FROM components c JOIN words w ON w.id=c.entry"
                + " WHERE c.word=? ORDER BY c.entry,c.part LIMIT 24", new String[]{word})) {
            while (c.moveToNext()) {
                Identity identity = new Identity(c.getLong(0), -c.getInt(1));
                String definition = "来源词条：" + c.getString(4) + " · 词义属于完整词条：" + c.getString(8);
                Candidate candidate = new Candidate(identity.word, identity.variant, c.getString(2), "",
                        c.getString(5), c.getString(6), c.getString(7), definition, c.getString(9),
                        decodeSegments(c.getString(3)));
                out.put(identity, new Match(candidate, true, 1000 + out.size()));
            }
        }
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
                int score = (exact ? 0 : PREFIX_SCORE) + c.getInt(10) * 100 + priority * 10;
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
        try (Cursor c = db.rawQuery("SELECT source_key,raw_origin,language,native_status,forms,senses,"
                        + "pos,homonym,target FROM words WHERE id=?",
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
            return new Detail(c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                    c.getString(6), c.getString(7), c.getString(8), forms, senses);
        } catch (JSONException e) {
            throw new IllegalStateException("词典索引的词条数据损坏", e);
        }
    }

    List<Detail> details(Candidate candidate) {
        Set<Long> entries = new LinkedHashSet<>();
        entries.add(candidate.entryId());
        boolean component = candidate.variant() < 0;
        String query = component
                ? "SELECT entry,segments FROM components WHERE word=? ORDER BY entry,part"
                : "SELECT k.entry,v.segments FROM lookup k JOIN words w ON w.id=k.entry"
                        + " JOIN variants v ON v.entry=k.entry AND v.variant=k.variant"
                        + " WHERE k.kind=? AND k.key=? AND w.word=? ORDER BY k.weight,k.entry,k.variant";
        String[] args = component ? new String[]{candidate.word()}
                : new String[]{Integer.toString(Source.HANGUL.ordinal()), Pinyin.koreanKey(candidate.word()),
                        candidate.word()};
        try (Cursor c = db.rawQuery(query, args)) {
            while (c.moveToNext()) {
                if (candidate.segments().equals(decodeSegments(c.getString(1)))) entries.add(c.getLong(0));
            }
        }
        List<Detail> details = new ArrayList<>();
        for (long id : entries) {
            Detail item = detail(id);
            if (item != null) details.add(item);
        }
        return details;
    }

    @Override public void close() { db.close(); }
}
