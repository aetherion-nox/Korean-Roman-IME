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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import android.os.CancellationSignal;
import io.github.aetherionnox.koreanroman.core.Hangul;


final class DictionaryIndex implements AutoCloseable {
    enum Source { RR2000, MOE1959, PINYIN, LOAN, HANJA, HANGUL }
    record Match(Candidate candidate, int position) {
        boolean exact() { return position == 0; }
    }
    record Key(Source source, String text) {}
    private record Appearance(String word, List<Origin.Segment> segments) {}
    record Info(String name, int words) {}
    record Detail(String source, String rawOrigin, String language, String nativeStatus,
                  String pos, String homonym, String target,
                  List<String> forms, List<DictionarySources.Sense> meanings) {}

    private static final int VERSION = 1;
    private static final int MAX_MATCHES = 32;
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
        String surface = PhraseComponents.edgeHeadword(row.headword());
        if (surface.isEmpty()) surface = row.headword().trim().replace("^", " ").replace("-", "");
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
            putOrigins(aliases, pinyin, surface, pieces);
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

    private static void putOrigins(Map<Key, Integer> aliases, Pinyin pinyin, String surface, List<Origin.Segment> pieces) {
        if (pieces.isEmpty()) return;
        if (pieces.size() == 1) {
            Origin.Segment piece = pieces.get(0);
            KeyScope scope = scope(surface, piece.start(), piece.end());
            if (piece.kind() == Origin.Kind.LOAN) {
                put(aliases, Source.LOAN, scope.apply(Pinyin.latinKey(piece.spelling())), 0);
            } else {
                putHanja(aliases, pinyin, piece.spelling(), 0, scope);
                putPinyin(aliases, pinyin.readings(piece.spelling()), 0, scope);
            }
            return;
        }
        List<List<String>> pinyinParts = new ArrayList<>();
        StringBuilder fullSpelling = new StringBuilder();
        boolean hasHan = false;
        int previousEnd = 0;
        for (Origin.Segment piece : pieces) {
            KeyScope scope = scope(surface, piece.start(), piece.end());
            String spelling = piece.spelling();
            if (syllables(surface.substring(previousEnd, piece.start())) > 0 && previousEnd != 0) {
                fullSpelling.append('\uE000');
                pinyinParts.add(Collections.singletonList("\uE000"));
            }
            previousEnd = piece.end();
            fullSpelling.append(spelling);
            if (piece.kind() == Origin.Kind.LOAN) {
                String foreign = Pinyin.latinKey(spelling);
                put(aliases, Source.LOAN, scope.apply(foreign), 5);
                pinyinParts.add(Collections.singletonList(foreign));
                continue;
            }
            hasHan = true;
            putHanja(aliases, pinyin, spelling, 5, scope);
            List<String> readings = pinyin.readings(spelling);
            pinyinParts.add(readings);
            putPinyin(aliases, readings, 5, scope);
        }
        if (!hasHan) return;
        KeyScope whole = scope(surface, pieces.get(0).start(), pieces.get(pieces.size() - 1).end());
        putHanja(aliases, pinyin, fullSpelling.toString(), 0, whole);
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
        for (int i = 0; i < combinations.size(); i++) put(aliases, Source.PINYIN, whole.apply(combinations.get(i)), i);
    }

    // The private-use character marks material outside a partial origin alias. Normalizers
    // never produce it in a search key, and the existing table can store either format.
    private record KeyScope(boolean before, boolean after) {
        String apply(String key) {
            if (key.isEmpty() || !before && !after) return key;
            return (before ? "\uE000" : "") + key + (after ? "\uE000" : "");
        }
    }

    private static KeyScope scope(String surface, int start, int end) {
        boolean before = false, after = false;
        for (int i = 0; i < start; i++) before |= Hangul.isSyllable(surface.charAt(i));
        for (int i = end; i < surface.length(); i++) after |= Hangul.isSyllable(surface.charAt(i));
        return new KeyScope(before, after);
    }

    private static void putPinyin(Map<Key, Integer> aliases, List<String> readings, int weight, KeyScope scope) {
        for (String reading : readings) put(aliases, Source.PINYIN, scope.apply(reading), weight++);
    }

    private static void putHanja(Map<Key, Integer> aliases, Pinyin pinyin, String origin, int weight, KeyScope scope) {
        for (String form : pinyin.hanjaKeys(origin))
            put(aliases, Source.HANJA, scope.apply(Pinyin.koreanKey(form)), weight++);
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
                       boolean exactOnly, CancellationSignal signal) {
        List<Key> inputs = new ArrayList<>();
        String roman = Pinyin.latinKey(raw);
        boolean hangul = raw.codePoints().anyMatch(Hangul::isSyllable);
        if (korean && hangul) addInput(inputs, Source.HANGUL, Pinyin.koreanKey(raw));
        if (korean && !hangul) {
            addInput(inputs, Source.RR2000, roman);
            addInput(inputs, Source.MOE1959, roman);
        }
        if (pinyin) {
            boolean hanja = raw.codePoints().anyMatch(Origin::isHanja);
            addInput(inputs, hanja ? Source.HANJA : Source.PINYIN,
                    hanja ? Pinyin.koreanKey(raw) : Pinyin.key(raw));
        }
        if (loan) addInput(inputs, Source.LOAN, roman);

        RankedMatches ranked = new RankedMatches();
        if (!inputs.isEmpty()) query(ranked, inputs, exactOnly, signal);
        if (korean) {
            String composed = hangul ? raw : Romanizer.compose(raw, scheme);
            if (!composed.isEmpty()) findComponents(ranked, composed, signal);
        }
        return ranked.matches();
    }

    private static void addInput(List<Key> inputs, Source source, String key) {
        String needle = key.replace("\uE000", "");
        if (!needle.isEmpty()) inputs.add(new Key(source, needle));
    }

    private record Ranked(Match match, int length, String spelling) {
        private Candidate candidate() { return match.candidate(); }
    }

    private static final Comparator<Ranked> RANK = Comparator.comparingInt(Ranked::length)
            .thenComparingInt(r -> r.match().position()).thenComparing(Ranked::spelling)
            .thenComparing(r -> r.candidate().word()).thenComparingLong(r -> r.candidate().entryId())
            .thenComparingInt(r -> r.candidate().variant());

    /** A bounded top-K over the merged stream. An alias never consumes a second visible slot. */
    private static final class RankedMatches {
        private final TreeSet<Ranked> ordered = new TreeSet<>(RANK);
        private final Map<Appearance, Ranked> visible = new LinkedHashMap<>();

        boolean canPlace(int length) {
            return ordered.size() < MAX_MATCHES || length <= ordered.last().length();
        }

        void add(Candidate candidate, int length, int position) {
            Appearance appearance = new Appearance(candidate.word(), candidate.segments());
            Ranked previous = visible.get(appearance);
            String origin = candidate.origin();
            String spelling = Pinyin.koreanKey(origin.isEmpty() ? candidate.word() : origin).toLowerCase(Locale.ROOT);
            Ranked incoming = new Ranked(new Match(candidate, position), length, spelling);
            if (previous != null) {
                Ranked first = RANK.compare(previous, incoming) <= 0 ? previous : incoming;
                Ranked other = first == previous ? incoming : previous;
                Candidate representative = first.candidate();
                if (!Conjugator.supports(representative.word(), representative.pos())
                        && Conjugator.supports(other.candidate().word(), other.candidate().pos()))
                    representative = other.candidate();
                incoming = new Ranked(new Match(representative, first.match().position()), length, spelling);
                ordered.remove(previous);
            }
            ordered.add(incoming);
            visible.put(appearance, incoming);
            if (ordered.size() > MAX_MATCHES) {
                Ranked removed = ordered.pollLast();
                Candidate word = removed.candidate();
                visible.remove(new Appearance(word.word(), word.segments()));
            }
        }

        List<Match> matches() {
            List<Match> result = new ArrayList<>(ordered.size());
            for (Ranked ranked : ordered) result.add(ranked.match());
            return result;
        }
    }

    private static int syllables(String word) {
        int count = 0;
        for (int i = 0; i < word.length(); i++) if (Hangul.isSyllable(word.charAt(i))) count++;
        return count;
    }

    private void findComponents(RankedMatches out, String word, CancellationSignal signal) {
        if (!hasComponents) return;
        String key = Pinyin.koreanKey(word);
        try (Cursor existing = db.rawQuery("SELECT 1 FROM lookup WHERE kind=? AND key=? LIMIT 1",
                new String[]{Integer.toString(Source.HANGUL.ordinal()), key}, signal)) {
            if (existing.moveToFirst()) return;
        }
        try (Cursor c = db.rawQuery("SELECT c.entry,c.part,c.word,c.segments,c.evidence,w.homonym,"
                + "w.target,w.language,w.definition,w.native_status FROM components c JOIN words w ON w.id=c.entry"
                + " WHERE c.word=?", new String[]{word}, signal)) {
            while (c.moveToNext()) {
                String surface = c.getString(2);
                int length = syllables(surface);
                if (!out.canPlace(length)) continue;
                String definition = "来源词条：" + c.getString(4) + " · 词义属于完整词条：" + c.getString(8);
                Candidate candidate = new Candidate(c.getLong(0), -c.getInt(1), surface, "",
                        c.getString(5), c.getString(6), c.getString(7), definition, c.getString(9),
                        decodeSegments(c.getString(3)));
                out.add(candidate, length, 0);
            }
        }
    }

    private void query(RankedMatches out, List<Key> inputs, boolean exactOnly, CancellationSignal signal) {
        List<String> args = new ArrayList<>();
        for (Key input : inputs) {
            args.add(Integer.toString(input.source().ordinal()));
            args.add(input.text());
        }
        String positions = exactOnly ? "0" : "CASE WHEN k.key=i.needle THEN 0"
                + " WHEN instr(k.key,i.needle)=1 THEN 1"
                + " WHEN instr(k.key,i.needle)+length(i.needle)-1=length(k.key) THEN 3 ELSE 2 END";
        String sql = "WITH inputs(kind,needle) AS (VALUES "
                + android.text.TextUtils.join(",", Collections.nCopies(inputs.size(), "(?,?)"))
                + "), matched AS (SELECT k.entry,k.variant,MIN(" + positions + ") AS position"
                + " FROM inputs i CROSS JOIN lookup k ON k.kind=CAST(i.kind AS INTEGER) AND "
                + (exactOnly ? "k.key=i.needle" : "instr(k.key,i.needle)>0")
                + " GROUP BY k.entry,k.variant)"
                + " SELECT m.entry,m.variant,w.word,w.pos,w.homonym,w.target,w.language,"
                + "w.definition,w.native_status,v.segments,m.position FROM matched m"
                + " JOIN words w ON w.id=m.entry JOIN variants v ON v.entry=m.entry AND v.variant=m.variant";
        try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]), signal)) {
            while (c.moveToNext()) {
                if (signal != null) signal.throwIfCanceled();
                String word = c.getString(2);
                int length = syllables(word), position = c.getInt(10);
                if (!out.canPlace(length)) continue;
                Candidate candidate = new Candidate(c.getLong(0), c.getInt(1), word,
                        c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7),
                        c.getString(8), decodeSegments(c.getString(9)));
                out.add(candidate, length, position);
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
