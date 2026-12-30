package io.github.aetherionnox.koreanroman.dict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import io.github.aetherionnox.koreanroman.core.BuiltinPredicates;
import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.FuzzyRules;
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
    enum Source { RR2000, MOE1959, PINYIN, LOAN, HANJA, HANGUL, JAPANESE, INFLECTED, PINYIN_PREVIEW }
    record Quality(int tier, int position) implements Comparable<Quality> {
        @Override public int compareTo(Quality other) {
            int order = Integer.compare(tier, other.tier);
            return order != 0 ? order : Integer.compare(position, other.position);
        }
    }
    record Match(Candidate candidate, Quality quality, Map<Source, Quality> channels) {
        boolean exact() { return quality.tier() == 0 && quality.position() == 0; }

        int badges() {
            for (Source source : new Source[]{Source.RR2000, Source.MOE1959, Source.HANGUL, Source.INFLECTED})
                if (quality.equals(channels.get(source))) return 0;
            int flags = quality.equals(channels.get(Source.PINYIN)) ? DictionaryStore.PINYIN_BADGE : 0;
            if (quality.equals(channels.get(Source.LOAN))) flags |= DictionaryStore.LOAN_BADGE;
            if (quality.equals(channels.get(Source.JAPANESE))) flags |= DictionaryStore.JAPANESE_BADGE;
            return flags;
        }
    }
    record Key(Source source, String text) {}
    private record Appearance(String word, List<Origin.Segment> segments) {}
    record Info(String name, int words) {}
    record Detail(String source, String rawOrigin, String language, String nativeStatus,
                  String pos, String homonym, String target,
                  List<String> forms, List<DictionarySources.Sense> meanings) {}

    static final int VERSION = 2;
    private static final int MAX_MATCHES = 32;
    private final SQLiteDatabase db;
    private final boolean hasComponents;
    private final boolean hasSpellingIndex;
    private final boolean spellingPending;
    private final boolean hasInflections;
    private final boolean packedInflections;
    private final boolean compactPinyin;
    private final Pinyin pinyinData;
    private volatile boolean shortIndexReady;
    private volatile PinyinFilter pinyinFilter;
    private volatile RomanPostings aliases;
    private volatile PackedRows packedRows;
    private volatile ScriptPostings scripts;
    private volatile PinyinPostings readingsIndex;
    private final Map<Long, Candidate> hydrated = new LinkedHashMap<Long, Candidate>(256, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Candidate> entry) {
            return size() > 4096;
        }
    };

    static boolean compatible(File file) {
        if (!file.isFile()) return false;
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(file.getPath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS)) {
            return db.getVersion() == VERSION;
        }
    }

    DictionaryIndex(File index) {
        this(index, null);
    }

    DictionaryIndex(File index, Pinyin pinyinData) {
        this.pinyinData = pinyinData;
        db = SQLiteDatabase.openDatabase(index.getPath(), null,
                SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING
                        | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
        if (db.getVersion() != VERSION) {
            db.close();
            throw new IllegalStateException("词典索引版本已更改，请重新建立索引");
        }
        try (Cursor table = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='components'", null)) {
            hasComponents = table.moveToFirst();
        }
        try (Cursor table = db.rawQuery("SELECT name FROM sqlite_master"
                + " WHERE name IN ('inflection_forms','inflections') ORDER BY name", null)) {
            hasInflections = table.moveToFirst();
            packedInflections = hasInflections && table.getString(0).equals("inflection_forms");
        }
        compactPinyin = compactPinyin(db);
        spellingPending = FuzzyLookup.pending(db);
        hasSpellingIndex = !spellingPending && FuzzyLookup.available(db);
    }

    // Optional covering tables for the immutable main dictionary. Existing indexes
    // remain usable while a separate writer builds them, or if storage is low.
    void prepareShortIndex(File file, android.content.Context context) throws IOException {
        if (!sharedPinyin() || shortIndexReady) return;
        try (SQLiteDatabase writer = openWriter(file)) {
            Pinyin data = null;
            writer.beginTransactionNonExclusive();
            try {
                if (android.database.DatabaseUtils.longForQuery(writer,
                        "SELECT count(*) FROM sqlite_master WHERE type='table' AND name IN "
                        + "('short_lookup_v1','short_pinyin_v1')", null) != 2) {
                    writer.execSQL("CREATE TABLE short_lookup_v1 (kind INTEGER NOT NULL, key TEXT NOT NULL,"
                            + " entry INTEGER NOT NULL, variant INTEGER NOT NULL,"
                            + " PRIMARY KEY(kind,key,entry,variant)) WITHOUT ROWID");
                    // Count Hangul syllables exactly as syllables() does, including mixed-script entries.
                    writer.execSQL("INSERT OR IGNORE INTO short_lookup_v1 SELECT kind,key,entry,variant FROM lookup"
                            + " WHERE entry IN (SELECT id FROM words WHERE word NOT GLOB '*[가-힣]*[가-힣]*')");
                    writer.execSQL("CREATE TABLE short_pinyin_v1 (letter TEXT NOT NULL, id INTEGER NOT NULL,"
                            + " key TEXT NOT NULL, PRIMARY KEY(letter,id)) WITHOUT ROWID");
                    data = new Pinyin(context);
                    try (Cursor keys = writer.rawQuery("SELECT s.id,s.key FROM spelling_keys s WHERE s.kind="
                            + Source.HANJA.ordinal() + " AND length(trim(s.key,char(57344)))=1"
                            + " AND EXISTS(SELECT 1 FROM lookup k WHERE k.kind=s.kind AND k.key=s.key AND k.weight=0)", null);
                         SQLiteStatement add = writer.compileStatement("INSERT INTO short_pinyin_v1 VALUES (?,?,?)")) {
                        while (keys.moveToNext()) {
                            String key = keys.getString(1);
                            int letters = 0;
                            for (String reading : data.scopedReadings(key)) {
                                for (int j = 0; j < reading.length(); j++) {
                                    int bit = reading.charAt(j) - 'a';
                                    if (bit >= 0 && bit < 26) letters |= 1 << bit;
                                }
                            }
                            add.bindLong(2, keys.getLong(0));
                            add.bindString(3, key);
                            while (letters != 0) {
                                add.bindString(1, String.valueOf((char) ('a' + Integer.numberOfTrailingZeros(letters))));
                                add.execute();
                                letters &= letters - 1;
                            }
                        }
                    }
                }
                writer.setTransactionSuccessful();
            } finally {
                writer.endTransaction();
            }
            shortIndexReady = true;
            writer.beginTransactionNonExclusive();
            try {
                PinyinFilter ready = PinyinFilter.loadOrBuild(writer, context, data);
                writer.setTransactionSuccessful();
                pinyinFilter = ready;
            } finally {
                writer.endTransaction();
            }
            // This runs on the existing index worker after the dictionary becomes
            // searchable. Do not allocate large tables under heap pressure.
            Runtime runtime = Runtime.getRuntime();
            long spare = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory());
            int budget = (int)Math.min(112L << 20, Math.min(runtime.maxMemory()/4, spare/3));
            if (budget >= (16 << 20)) {
                aliases = RomanPostings.load(writer, budget);
                int remaining = budget - (aliases == null ? 0 : (int)aliases.bytes());
                if (remaining >= (8 << 20))
                    readingsIndex = PinyinPostings.load(writer, context, data, remaining);
                if (readingsIndex != null) remaining -= (int)readingsIndex.estimatedBytes();
                if (remaining >= (2 << 20) && (aliases != null || readingsIndex != null))
                    packedRows = PackedRows.load(writer, remaining);
                if (packedRows != null) {
                    remaining -= packedRows.bytes();
                    if (remaining > (1 << 20)) scripts = ScriptPostings.load(writer, remaining);
                }
            }
        }
    }

    interface Progress { void update(String phase, int rows, int percent); }

    static void prepareBase(File index, String name, boolean preview) {
        try (SQLiteDatabase db = openWriter(index)) {
            if (db.getVersion() == VERSION) return;
            db.beginTransactionNonExclusive();
            try {
                createBaseSchema(db, name, preview);
                db.execSQL("CREATE TABLE compact_pinyin (format INTEGER)");
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
    }

    private static boolean compactPinyin(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery("SELECT 1 FROM sqlite_master WHERE name='compact_pinyin'", null)) {
            return c.moveToFirst();
        }
    }

    static void createBaseSchema(SQLiteDatabase db, String name, boolean preview) {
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
                + " entry INTEGER NOT NULL, variant INTEGER NOT NULL,"
                + " PRIMARY KEY(kind,key,weight,entry,variant)) WITHOUT ROWID");
        FuzzyLookup.prepare(db);
        db.execSQL("INSERT INTO metadata VALUES (?,0)", new Object[]{name});
        db.setVersion(VERSION);
        db.execSQL("CREATE TABLE base_progress (member INTEGER NOT NULL, row_position INTEGER NOT NULL)");
        db.execSQL("INSERT INTO base_progress VALUES (0,?)", new Object[]{Long.MIN_VALUE});
        if (preview) createLookupIndexes(db);
    }

    static void dropDerivedSchema(SQLiteDatabase db) {
        for (String table : new String[]{"metadata", "words", "variants", "components", "lookup",
                "short_lookup_v1", "short_pinyin_v1", "pinyin_filter_v1", "base_progress", "spelling_build", "spelling_grams", "spelling_keys", "inflections",
                "inflection_forms", "inflection_prefixes"})
            db.execSQL("DROP TABLE IF EXISTS " + table);
    }

    static int build(File index, File source, boolean zip, String name, Pinyin pinyin,
                     Progress progress, java.util.function.IntConsumer preview) throws IOException {
        prepareBase(index, name, preview != null);
        try (SQLiteDatabase db = openWriter(index)) {
            db.execSQL("PRAGMA temp_store=FILE");
            db.execSQL("PRAGMA cache_size=-8000");
            boolean compact = compactPinyin(db);
            int committed = (int) android.database.DatabaseUtils.longForQuery(db, "SELECT words FROM metadata", null);
            DictionarySources.Position resume;
            try (Cursor c = db.rawQuery("SELECT member,row_position FROM base_progress", null)) {
                if (!c.moveToFirst()) return committed;
                resume = new DictionarySources.Position(c.getInt(0), c.getLong(1));
            }
            progress.update("处理词条", committed, -1);
            if (preview != null && committed > 0) preview.accept(committed);
            db.beginTransactionNonExclusive();
            try (SQLiteStatement words = db.compileStatement("INSERT INTO words VALUES (?,?,?,?,?,?,?,?,?,?,?,?)");
                 SQLiteStatement variants = db.compileStatement("INSERT INTO variants VALUES (?,?,?)");
                 LookupBatch keys = new LookupBatch(db);
                 SQLiteStatement components = db.compileStatement("INSERT INTO components VALUES (?,?,?,?,?)")) {
                int[] count = {committed};
                int[] checkpoint = {committed + Math.min(Math.max(committed, 2048), 32768)};
                long[] work = {0, 0};
                java.util.function.BiConsumer<DictionarySources.Word, DictionarySources.Position> onEntry = (row, position) -> {
                    int id = ++count[0];
                    putWord(row, id, pinyin, words, variants, keys, surface(row.headword()), null, compact);
                    putComponents(row, id, components);
                    if (id == checkpoint[0]) {
                        keys.flush();
                        updateCount(db, id);
                        db.execSQL("UPDATE base_progress SET member=?, row_position=?",
                                new Object[]{position.member(), position.row()});
                        db.setTransactionSuccessful();
                        db.endTransaction();
                        db.beginTransactionNonExclusive();
                        if (preview != null) preview.accept(id);
                        checkpoint[0] += Math.min(checkpoint[0], 32768);
                    }
                    if ((id & 255) == 0) {
                        long done = zip ? work[0] : id;
                        int percent = work[1] > 0 ? (int) Math.min(98, (double) done / work[1] * 98) : 0;
                        progress.update("处理词条", id, percent);
                    }
                };
                if (zip) DictionarySources.zip(source, resume, onEntry, (done, total) -> {
                    work[0] = done;
                    work[1] = total;
                });
                else DictionarySources.sqlite(source, resume, onEntry, total -> work[1] = total);
                keys.flush();
                if (count[0] == 0) throw new IOException("词典为空");
                progress.update("完成基础查询索引", count[0], -1);
                createLookupIndexes(db);
                updateCount(db, count[0]);
                db.execSQL("DELETE FROM base_progress");
                db.setTransactionSuccessful();
                return count[0];
            } finally {
                db.endTransaction();
            }
        }
    }

    static SQLiteDatabase openWriter(File file) {
        return SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.CREATE_IF_NECESSARY
                | SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
    }

    static void reclaimWal(File file) {
        File wal = new File(file.getPath() + "-wal");
        if (wal.length() < 4L * 1024 * 1024) return;
        try (SQLiteDatabase db = openWriter(file)) {
            try (Cursor timeout = db.rawQuery("PRAGMA busy_timeout=250", null)) {
                timeout.moveToFirst();
            }
            try (Cursor result = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
                if (result.moveToFirst() && result.getInt(0) != 0)
                    android.util.Log.w("RomanIME", "Dictionary WAL checkpoint busy", null);
            }
        } catch (RuntimeException unavailable) {
            // Typing and dictionary activation do not depend on maintenance succeeding.
            android.util.Log.w("RomanIME", "Could not reclaim dictionary WAL", unavailable);
        }
    }

    private static void createLookupIndexes(SQLiteDatabase db) {
        db.execSQL("CREATE INDEX IF NOT EXISTS component_word ON components (word,entry,part)");
        // A build interrupted in an earlier version can still have the old rowid table.
        try (Cursor c = db.rawQuery("SELECT sql FROM sqlite_master WHERE name='lookup' AND type='table'", null)) {
            if (c.moveToFirst() && c.getString(0).contains("WITHOUT ROWID")) return;
        }
        db.execSQL("CREATE INDEX IF NOT EXISTS lookup_prefix ON lookup (kind,key,weight,entry,variant)");
    }

    private static void updateCount(SQLiteDatabase db, int count) {
        db.execSQL("UPDATE metadata SET words=?", new Object[]{count});
    }

    static void buildSpelling(File file, Pinyin pinyin, Progress progress) {
        try (SQLiteDatabase db = openWriter(file)) {
            FuzzyLookup.build(db, compactPinyin(db) ? pinyin : null, progress);
        }
    }

    boolean inflectionsPending() { return !hasInflections; }

    static void prepareInflections(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE inflections (key TEXT NOT NULL, entry INTEGER NOT NULL,"
                + " PRIMARY KEY(key,entry)) WITHOUT ROWID");
    }

    static void buildInflections(File file, Progress progress) {
        try (SQLiteDatabase db = openWriter(file)) {
            try (Cursor table = db.rawQuery("SELECT 1 FROM sqlite_master"
                    + " WHERE name IN ('inflections','inflection_forms')", null)) {
                if (table.moveToFirst()) return;
            }
            progress.update("统计待检查的词条", 0, -1);
            long total = android.database.DatabaseUtils.longForQuery(db,
                    "SELECT count(*) FROM words WHERE word LIKE '%다'", null);
            progress.update("建立活用反查索引", 0, 0);
            int scanned = 0;
            db.beginTransactionNonExclusive();
            try (PackedInflections packed = new PackedInflections(db);
                 Cursor words = db.rawQuery("SELECT id,word,pos,forms FROM words WHERE word LIKE '%다'", null)) {
                while (words.moveToNext()) {
                    int processed = scanned++;
                    if (processed > 0 && processed % 256 == 0) {
                        progress.update("建立活用反查索引", processed,
                                (int) Math.min(99, processed * 100L / Math.max(1, total)));
                    }
                    String lemma = words.getString(1);
                    String pos = words.getString(2);
                    if (!Conjugator.supports(lemma, pos)) continue;
                    packed.add(words.getLong(0), inflectionKeys(lemma, pos, decodeForms(words.getString(3))));
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            progress.update("建立活用反查索引", scanned, 100);
        }
    }

    static void indexInflections(SQLiteDatabase db, long id, String lemma, String pos, List<String> attested) {
        if (!Conjugator.supports(lemma, pos)) return;
        try (SQLiteStatement insert = db.compileStatement("INSERT OR IGNORE INTO inflections VALUES (?,?)")) {
            insert.bindLong(2, id);
            for (String key : inflectionKeys(lemma, pos, attested)) {
                insert.bindString(1, key);
                insert.execute();
            }
        }
    }

    private static Set<String> inflectionKeys(String lemma, String pos, List<String> attested) {
        Set<String> surfaces = new LinkedHashSet<>(attested);
        for (Conjugator.Style style : Conjugator.Style.values()) {
            for (boolean honorific : new boolean[]{false, true}) {
                for (Conjugator.Form form : Conjugator.forms(lemma, pos, attested, style, honorific))
                    surfaces.add(form.text());
            }
        }
        surfaces.remove(lemma);
        Set<String> keys = new TreeSet<>();
        for (String raw : surfaces) {
            String form = raw.trim();
            if (form.isEmpty() || !form.chars().allMatch(c -> Hangul.isSyllable(c) || c == ' ')) continue;
            keys.add(Pinyin.koreanKey(form));
            for (Romanizer.Scheme scheme : Romanizer.Scheme.values()) keys.addAll(Romanizer.spellings(form, scheme));
        }
        keys.remove("");
        return keys;
    }

    boolean spellingPending() { return spellingPending; }

    static String surface(String headword) {
        String edge = PhraseComponents.edgeHeadword(headword);
        if (!edge.isEmpty()) return edge;
        String normalized = headword.trim().replace("^", " ").replace("-", "");
        return normalized.isEmpty() ? headword.trim() : normalized;
    }

    private static void putWord(DictionarySources.Word row, int id, Pinyin pinyin,
                                SQLiteStatement words, SQLiteStatement variants, LookupBatch keys,
                                String surface, List<List<Origin.Segment>> checkedOrigins, boolean compact) {
        JSONArray senses = new JSONArray();
        String definition = "";
        for (DictionarySources.Sense sense : row.senses()) {
            if (definition.isEmpty()) definition = sense.definition();
            senses.put(new JSONArray().put(sense.number()).put(sense.definition()));
        }
        List<List<Origin.Segment>> origins = new ArrayList<>();
        if (checkedOrigins != null) origins.addAll(checkedOrigins);
        else for (String raw : row.origins()) {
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
            putOrigins(aliases, pinyin, surface, pieces, compact);
            for (Map.Entry<Key, Integer> alias : aliases.entrySet()) {
                keys.add(alias.getKey(), alias.getValue(), id, i);
            }
        }
    }

    static void putCustom(SQLiteDatabase db, DictionarySources.Word row, int id, Pinyin pinyin,
                          CustomEntryValidator.Checked checked) {
        try (SQLiteStatement words = db.compileStatement("INSERT INTO words VALUES (?,?,?,?,?,?,?,?,?,?,?,?)");
             SQLiteStatement variants = db.compileStatement("INSERT INTO variants VALUES (?,?,?)");
             LookupBatch keys = new LookupBatch(db);
             SQLiteStatement components = db.compileStatement("INSERT INTO components VALUES (?,?,?,?,?)")) {
            putWord(row, id, pinyin, words, variants, keys, surface(checked.prototype()), checked.segments(), false);
            keys.flush();
            if (!checked.segments().isEmpty())
                putComponents(row, id, components, Collections.singletonList(checked.indexOrigin()));
        }
    }

    String unambiguousPos(String surface) {
        String pos = "";
        try (Cursor c = db.rawQuery("SELECT DISTINCT w.pos FROM lookup k JOIN words w ON w.id=k.entry"
                        + " WHERE k.kind=? AND k.key=? AND w.word=? AND w.pos<>'' LIMIT 2",
                new String[]{Integer.toString(Source.HANGUL.ordinal()), Pinyin.koreanKey(surface), surface})) {
            if (c.moveToFirst()) pos = c.getString(0);
            return c.moveToNext() ? "" : pos;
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
        putComponents(row, id, insert, row.origins());
    }

    private static void putComponents(DictionarySources.Word row, int id, SQLiteStatement insert, List<String> origins) {
        String title = row.headword();
        if (title.length() > 22 || title.chars().allMatch(io.github.aetherionnox.koreanroman.core.Hangul::isSyllable)) return;
        int part = 0;
        for (String origin : origins) {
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

    private static void putOrigins(Map<Key, Integer> aliases, Pinyin pinyin, String surface, List<Origin.Segment> pieces, boolean compact) {
        if (pieces.isEmpty()) return;
        if (pieces.size() == 1) {
            Origin.Segment piece = pieces.get(0);
            KeyScope scope = scope(surface, piece.start(), piece.end());
            if (piece.kind() == Origin.Kind.LOAN) {
                put(aliases, Source.LOAN, scope.apply(Pinyin.latinKey(piece.spelling())), 0);
            } else {
                putHanja(aliases, pinyin, piece.spelling(), 0, scope);
                List<String> readings = pinyin == null ? Collections.emptyList() : pinyin.readings(piece.spelling());
                if (compact && piece.spelling().codePoints().allMatch(Origin::isHanja)
                        && piece.spelling().equals(Pinyin.koreanKey(piece.spelling()))) {
                    if (!readings.isEmpty())
                        put(aliases, Source.PINYIN_PREVIEW, scope.apply(readings.get(0)), 0);
                } else {
                    putPinyin(aliases, readings, 0, scope);
                }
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
            List<String> readings = pinyin == null ? Collections.emptyList() : pinyin.readings(spelling);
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
        for (String form : pinyin == null ? Collections.singletonList(origin) : pinyin.hanjaKeys(origin))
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
                       boolean exactOnly, FuzzyConfig options, JapaneseReadings japanese, CancellationSignal signal) {
        return searchAll(raw, scheme, korean, pinyin, loan, exactOnly, options, japanese, null, signal, this);
    }

    static List<Match> singleHanjaMatches(SingleHanja table, String key, Map<String, Integer> japanese) {
        RankedMatches ranked = new RankedMatches(MAX_MATCHES, Collections.emptySet());
        addStandalone(ranked, table, key, japanese);
        return ranked.matches();
    }

    private static void addStandalone(RankedMatches ranked, SingleHanja table, String pinyinKey,
                                      Map<String, Integer> japanese) {
        if (table == null) return;
        if (!pinyinKey.isEmpty()) for (Candidate candidate : table.find(pinyinKey))
            ranked.addSingleHanja(candidate, Source.PINYIN);
        japanese.forEach((origin, quality) -> {
            if (quality == 0) for (Candidate candidate : table.findOrigin(origin))
                ranked.addSingleHanja(candidate, Source.JAPANESE);
        });
    }

    static List<Match> searchAll(String raw, Romanizer.Scheme scheme, boolean korean, boolean pinyin, boolean loan,
                                 boolean exactOnly, FuzzyConfig options, JapaneseReadings japanese,
                                 SingleHanja singleHanja, CancellationSignal signal, DictionaryIndex... indexes) {
        return searchAll(raw, scheme, korean, pinyin, loan, exactOnly, options, japanese,
                singleHanja, signal, false, indexes);
    }

    static List<Match> searchAll(String raw, Romanizer.Scheme scheme, boolean korean, boolean pinyin, boolean loan,
                                 boolean exactOnly, FuzzyConfig options, JapaneseReadings japanese,
                                 SingleHanja singleHanja, CancellationSignal signal, boolean directCodas,
                                 DictionaryIndex... indexes) {
        List<Key> inputs = new ArrayList<>();
        String roman = Pinyin.latinKey(raw);
        boolean hangul = raw.codePoints().anyMatch(Hangul::isSyllable);
        if (korean && hangul) addInput(inputs, Source.HANGUL, Pinyin.koreanKey(raw));
        // The mechanical RR index already stores every word with its final
        // consonant classes normalized. Use it for full/prefix/infix searches;
        // no new index and no enumeration of spelling combinations is needed.
        String canonical = korean && !hangul && directCodas && scheme == Romanizer.Scheme.RR2000
                && raw.chars().allMatch(c -> c < 128 || c == '’')
                ? Romanizer.canonicalCodaSearchKey(raw) : "";
        List<Key> equivalentInputs = new ArrayList<>();
        if (korean && !hangul) {
            String markedRoman = raw.chars().allMatch(c -> c < 128) ? roman : FuzzyRules.koreanKey(raw);
            if (canonical.isEmpty()) {
                addInput(inputs, Source.RR2000, markedRoman);
                addInput(inputs, Source.MOE1959, markedRoman);
            } else {
                addInput(inputs, Source.RR2000, canonical);
                // Retain exact explicitly typed legacy/contextual spellings, but
                // do not let different raw keys drive different broad searches.
                if (!canonical.equals(markedRoman))
                    addInput(equivalentInputs, Source.RR2000, markedRoman);
                addInput(equivalentInputs, Source.MOE1959, markedRoman);
            }
        }
        if (korean && !hangul && scheme == Romanizer.Scheme.RR2000
                && (directCodas || Romanizer.compose(raw, scheme).isEmpty())) {
            for (String key : Romanizer.equivalentCodaSearchKeys(raw)) {
                if (key.equals(roman) || key.equals(canonical)) continue;
                addInput(equivalentInputs, Source.RR2000, key);
                addInput(equivalentInputs, Source.MOE1959, key);
            }
        }
        String pinyinKey = "";
        if (pinyin) {
            boolean hanja = raw.codePoints().anyMatch(Origin::isHanja);
            if (!hanja) pinyinKey = Pinyin.key(raw);
            addInput(inputs, hanja ? Source.HANJA : Source.PINYIN, hanja ? Pinyin.koreanKey(raw) : pinyinKey);
        }
        if (loan) {
            addInput(inputs, Source.LOAN, roman);
            if (options.enabled(FuzzyConfig.EQUIVALENTS)) {
                String equivalent = FuzzyRules.equivalent(roman);
                if (equivalent != null) addInput(inputs, Source.LOAN, equivalent);
            }
        }

        RankedMatches ranked = new RankedMatches(MAX_MATCHES, Collections.emptySet());
        Map<String, Integer> readings = japanese == null ? Collections.emptyMap()
                : japanese.find(raw, false, exactOnly, options, signal);
        // Seed exact standalone Hanja before expensive main-index scans.
        addStandalone(ranked, singleHanja, pinyinKey, readings);
        String composed = korean ? (hangul ? raw
                : Romanizer.compose(raw, scheme, Romanizer.CodaMode.DIRECT)) : "";
        // Only probe the existing Hangul index for a spelling not already covered by
        // either romanization index. No additional persisted aliases or prefix scans.
        List<Key> spellingInputs = new ArrayList<>();
        if (korean && !hangul && scheme == Romanizer.Scheme.RR2000) {
            String spelling = Romanizer.composeSpelling(raw);
            if (spelling.isEmpty()) spelling = composed;
            if (!spelling.isEmpty() && !Romanizer.spellings(spelling, Romanizer.Scheme.RR2000).contains(roman)
                    && !Romanizer.spellings(spelling, Romanizer.Scheme.MOE1959).contains(roman))
                addInput(spellingInputs, Source.HANGUL, Pinyin.koreanKey(spelling));
        }
        equivalentInputs = new ArrayList<>(new LinkedHashSet<>(equivalentInputs));
        for (DictionaryIndex index : indexes) {
            if (index == null) continue;
            if (!inputs.isEmpty()) index.query(ranked, inputs, exactOnly, signal);
            if (!equivalentInputs.isEmpty()) index.query(ranked, equivalentInputs, true, signal);
            if (!spellingInputs.isEmpty()) index.query(ranked, spellingInputs, true, signal);
            if (index.sharedPinyin() && !pinyinKey.isEmpty()) {
                index.querySharedPinyin(ranked, new FuzzyRules.Needle(pinyinKey, 0, false), exactOnly, signal);
            }
            index.queryJapanese(ranked, readings, exactOnly, signal);
            if (!composed.isEmpty()) index.findComponents(ranked, composed, signal);
            if (korean && index.hasInflections && !composed.equals("다")) {
                String key = hangul ? Pinyin.koreanKey(raw) : FuzzyRules.koreanKey(raw);
                if (!key.isEmpty()) index.queryInflections(ranked, key, signal);
                if (!canonical.isEmpty() && !canonical.equals(key))
                    index.queryInflections(ranked, canonical, signal);
            }
        }
        addStandalone(ranked, singleHanja, pinyinKey, readings);
        return ranked.matches();
    }

    List<Match> searchFuzzy(String raw, Romanizer.Scheme scheme, boolean roman, boolean pinyin, boolean loan,
                            FuzzyConfig options, List<DictionaryStore.Hit> normal, JapaneseReadings japanese,
                            CancellationSignal signal) {
        return searchFuzzyAll(raw, scheme, roman, pinyin, loan, options, normal, japanese, signal, this);
    }

    Map<String, List<Match>> prepareShortRomanPreview() {
        Map<String, List<Match>> preview = new LinkedHashMap<>();
        String sql = MATCH_FIELDS + ",m.key" + MATCH_JOIN.replace("FROM matched m",
                "FROM (SELECT entry,variant,kind,key,0 AS quality FROM lookup"
                + " WHERE kind IN (0,1) AND length(key) BETWEEN 1 AND 3"
                + " AND key NOT GLOB '*[^a-z]*') m")
                + " ORDER BY length(m.key),m.key,m.entry,m.variant,m.kind";
        try (Cursor c = db.rawQuery(sql, null)) {
            String key = "";
            RankedMatches group = new RankedMatches(8, Set.of());
            while (c.moveToNext()) {
                String next = c.getString(13);
                if (!next.equals(key)) {
                    if (!key.isEmpty()) preview.put(key, group.matches());
                    if (preview.size() == 1024) return preview;
                    key = next;
                    group = new RankedMatches(8, Set.of());
                }
                String word = c.getString(2);
                Candidate item = new Candidate(c.getLong(0), c.getInt(1), word, c.getString(3),
                        c.getString(4), c.getString(5), c.getString(6), c.getString(7),
                        c.getString(8), decodeSegments(c.getString(9)),
                        BuiltinPredicates.find(word) == null ? List.of() : decodeForms(c.getString(12)));
                group.add(item, syllables(word), new Quality(0, 0), Source.values()[c.getInt(11)]);
            }
            if (!key.isEmpty()) preview.put(key, group.matches());
        }
        return preview;
    }

    static List<Match> searchFuzzyAll(String raw, Romanizer.Scheme scheme, boolean roman, boolean pinyin,
                                      boolean loan, FuzzyConfig options, List<DictionaryStore.Hit> normal,
                                      JapaneseReadings japanese, CancellationSignal signal, DictionaryIndex... indexes) {
        Set<String> normalWords = new LinkedHashSet<>();
        for (DictionaryStore.Hit hit : normal) normalWords.add(hit.candidate().word());
        RankedMatches ranked = new RankedMatches(normal.size() + 16, normalWords);
        for (DictionaryStore.Hit hit : normal) {
            Candidate candidate = hit.candidate();
            int length = syllables(candidate.word());
            for (DictionaryStore.ChannelMatch evidence : hit.channels()) {
                ranked.add(candidate, length, new Quality(evidence.tier(), evidence.position()),
                        Source.valueOf(evidence.channel()));
            }
        }
        Map<String, Integer> readings = japanese != null && options.enabled(FuzzyConfig.JAPANESE)
                ? japanese.find(raw, true, false, options, signal) : Collections.emptyMap();
        for (DictionaryIndex index : indexes) {
            if (index == null) continue;
            index.queryFuzzy(ranked, raw, scheme, roman, pinyin, loan, options, signal);
            index.queryJapanese(ranked, readings, false, signal);
        }
        List<Match> combined = new ArrayList<>();
        for (DictionaryStore.Hit hit : normal) {
            Match match = ranked.forCandidate(hit.candidate());
            if (match != null) combined.add(match);
            else {
                Map<Source, Quality> channels = new java.util.EnumMap<>(Source.class);
                for (DictionaryStore.ChannelMatch evidence : hit.channels())
                    channels.put(Source.valueOf(evidence.channel()), new Quality(evidence.tier(), evidence.position()));
                Quality quality = channels.values().stream().min(Quality::compareTo).orElse(new Quality(0, 0));
                combined.add(new Match(hit.candidate(), quality, channels));
            }
        }
        Set<Appearance> seen = new LinkedHashSet<>();
        for (DictionaryStore.Hit hit : normal) seen.add(new Appearance(hit.candidate().word(), hit.candidate().segments()));
        for (Match match : ranked.matches()) if (match.quality().tier() > 0
                && seen.add(new Appearance(match.candidate().word(), match.candidate().segments()))) combined.add(match);
        return combined;
    }

    private void queryFuzzy(RankedMatches ranked, String raw, Romanizer.Scheme scheme, boolean roman,
                            boolean pinyin, boolean loan, FuzzyConfig options, CancellationSignal signal) {
        List<FuzzyLookup.Probe> probes = FuzzyLookup.probes(db, hasSpellingIndex, raw, scheme,
                roman, pinyin, loan, options, signal, pinyinFilter, aliases);
        if (pinyin && sharedPinyin() && options.enabled(FuzzyConfig.MASTER)) {
            int count = 0;
            for (FuzzyRules.Needle needle : FuzzyRules.pinyin(Pinyin.key(raw), options)) {
                if (count++ == FuzzyLookup.MAX_NEEDLES_PER_CHANNEL) break;
                querySharedPinyin(ranked, needle, false, signal);
            }
        }
        // Android SQLite builds can have the historical 999 variable limit.
        for (int start = 0; start < probes.size(); start += 160) {
            List<FuzzyLookup.Probe> batch = probes.subList(start, Math.min(probes.size(), start + 160));
            List<String> args = new ArrayList<>();
            PackedRows packed = packedRows;
            RomanPostings table = aliases;
            if (packed != null && table != null) {
                long[] matches = table.fuzzy(batch, signal);
                if (matches != null) {
                    readGrouped(packed, ranked, matches, signal);
                    continue;
                }
            }
            for (FuzzyLookup.Probe probe : batch) {
                args.add(Integer.toString(probe.key().source().ordinal()));
                args.add(probe.key().text());
                args.add(Integer.toString(probe.position()));
                args.add(Integer.toString(probe.tier()));
            }
            String sql = "WITH inputs(kind,needle,position,tier) AS (VALUES "
                    + android.text.TextUtils.join(",", Collections.nCopies(batch.size(), "(?,?,?,?)"))
                    + "), matched AS (SELECT k.entry,k.variant,k.kind,"
                    + " MIN(CAST(i.tier AS INTEGER)*4+CAST(i.position AS INTEGER)) AS quality"
                    + " FROM inputs i CROSS JOIN lookup k ON k.kind=CAST(i.kind AS INTEGER) AND k.key=i.needle"
                    + " GROUP BY k.entry,k.variant,k.kind) " + MATCH_COLUMNS;
            readMatches(ranked, sql, args, signal);
        }
    }

    private static void addInput(List<Key> inputs, Source source, String key) {
        String needle = key.replace("\uE000", "");
        if (!needle.isEmpty()) inputs.add(new Key(source, needle));
    }

    private record Ranked(Match match, int length, String reading, String spelling) {
        private Candidate candidate() { return match.candidate(); }
    }

    // Quality is channel-neutral. Group equal Hangul readings inside each quality
    // band before resorting to origin script, which need not be the input script.
    // The first four comparisons dominate the top-K loop. Compare primitives
    // directly instead of chaining comparator invocations on every tree edge.
    private static final Comparator<Ranked> RANK = (a, b) -> {
        Quality x = a.match().quality(), y = b.match().quality();
        int order = Integer.compare(x.tier(), y.tier());
        if (order == 0) order = Boolean.compare(x.position() != 0, y.position() != 0);
        if (order == 0) order = Integer.compare(a.length(), b.length());
        if (order == 0) order = Integer.compare(x.position(), y.position());
        if (order == 0) order = a.reading().compareTo(b.reading());
        if (order != 0) return order;
        Candidate left = a.candidate(), right = b.candidate();
        long li = left.entryId(), ri = right.entryId();
        order = Boolean.compare(li == 0, ri == 0);
        if (order == 0) order = a.spelling().compareTo(b.spelling());
        if (order == 0) order = Boolean.compare(li >= 0, ri >= 0);
        if (order == 0) order = left.word().compareTo(right.word());
        if (order == 0) order = Long.compare(Math.abs(li), Math.abs(ri));
        return order != 0 ? order : Integer.compare(left.variant(), right.variant());
    };

    /** A bounded top-K over the merged stream. An alias never consumes a second visible slot. */
    static final class RankedMatches {
        private final TreeSet<Ranked> ordered = new TreeSet<>(RANK);
        private final Map<Appearance, Ranked> visible = new LinkedHashMap<>();

        // A negative word test avoids hashing/scanning segment lists for
        // losing rows. A collision always falls back to exact equality.
        private final long[] possible = new long[16];
        private Ranked cutoff;
        private Ranked lastRanked() {
            if (cutoff == null) cutoff = ordered.last();
            return cutoff;
        }

        private final int limit;
        private final Set<String> normalWords;

        RankedMatches(int limit, Set<String> normalWords) {
            this.limit = limit;
            this.normalWords = normalWords;
        }

        boolean canPlace(String word, int length, int tier, int position) {
            if (ordered.size() < limit || normalWords.contains(word)) return true;
            Ranked last = lastRanked();
            Quality cutoff = last.match().quality();
            if (tier != cutoff.tier()) return tier < cutoff.tier();
            boolean exact = position == 0, cutoffExact = cutoff.position() == 0;
            if (exact != cutoffExact) return exact;
            if (length != last.length()) return length < last.length();
            return position <= cutoff.position();
        }

        void addSingleHanja(Candidate candidate, Source source) {
            Ranked indexed = visible.get(new Appearance(candidate.word(), candidate.segments()));
            add(indexed == null ? candidate : indexed.candidate(), 1, new Quality(0, 0), source);
        }

        void add(Candidate candidate, int length, Quality quality, Source source) {
            String wordKey = candidate.word();
            int hash = wordKey.hashCode() * 0x9e3779b9;
            int block = hash >>> 28;
            long mask = 1L << (hash >>> 22);
            Appearance appearance = null;
            Ranked previous = null;
            if ((possible[block] & mask) != 0) {
                appearance = new Appearance(wordKey, candidate.segments());
                previous = visible.get(appearance);
            }
            String reading = Pinyin.koreanKey(wordKey).toLowerCase(Locale.ROOT);
            // With no earlier evidence to merge, a lexically later reading
            // cannot win a tie on every higher-priority ranking field.
            if (previous == null && ordered.size() >= limit) {
                Ranked last = lastRanked();
                if (length == last.length() && quality.equals(last.match().quality())
                        && reading.compareTo(last.reading()) > 0) return;
            }
            String origin = candidate.origin();
            String spelling = origin.isEmpty() ? reading : Pinyin.koreanKey(origin).toLowerCase(Locale.ROOT);
            Map<Source, Quality> channels = new java.util.EnumMap<>(Source.class);
            if (source != null) channels.put(source, quality);
            Ranked incoming = new Ranked(new Match(candidate, quality, channels), length, reading, spelling);
            if (previous != null) {
                Ranked first = RANK.compare(previous, incoming) <= 0 ? previous : incoming;
                Ranked other = first == previous ? incoming : previous;
                Candidate representative = first.candidate();
                if (first.match().quality().tier() == other.match().quality().tier()
                        && !Conjugator.supports(representative.word(), representative.pos())
                        && Conjugator.supports(other.candidate().word(), other.candidate().pos()))
                    representative = other.candidate();
                previous.match().channels().forEach((key, value) ->
                        channels.merge(key, value, (a, b) -> a.compareTo(b) <= 0 ? a : b));
                incoming = new Ranked(new Match(representative, first.match().quality(), channels), length, reading, spelling);
                ordered.remove(previous);
            }
            cutoff = null;
            ordered.add(incoming);
            possible[block] |= mask;
            if (appearance == null) appearance = new Appearance(wordKey, candidate.segments());
            visible.put(appearance, incoming);
            if (ordered.size() > limit) {
                Ranked removed = ordered.pollLast();
                Candidate word = removed.candidate();
                visible.remove(new Appearance(word.word(), word.segments()));
            }
        }

        Match forCandidate(Candidate candidate) {
            Ranked match = visible.get(new Appearance(candidate.word(), candidate.segments()));
            return match == null ? null : match.match();
        }

        List<Match> matches() {
            List<Match> result = new ArrayList<>(ordered.size());
            for (Ranked ranked : ordered) result.add(ranked.match());
            return result;
        }
    }

    static int syllables(String word) {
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
                if (!out.canPlace(surface, length, 0, 0)) continue;
                String definition = "来源词条：" + c.getString(4) + " · 词义属于完整词条：" + c.getString(8);
                Candidate candidate = new Candidate(c.getLong(0), -c.getInt(1), surface, "",
                        c.getString(5), c.getString(6), c.getString(7), definition, c.getString(9),
                        decodeSegments(c.getString(3)));
                out.add(candidate, length, new Quality(0, 0), Source.HANGUL);
            }
        }
    }

    private static final String MATCH_FIELDS = "SELECT m.entry,m.variant,w.word,w.pos,w.homonym,w.target,w.language,"
            + "w.definition,w.native_status,v.segments,m.quality,m.kind,w.forms";
    private static final String MATCH_JOIN = " FROM matched m JOIN words w ON w.id=m.entry"
            + " JOIN variants v ON v.entry=m.entry AND v.variant=m.variant";
    private static final String MATCH_COLUMNS = MATCH_FIELDS + MATCH_JOIN;

    private void queryInflections(RankedMatches out, String key, CancellationSignal signal) {
        String source = "SELECT f.entry,v.variant,1 AS quality," + Source.INFLECTED.ordinal() + " AS kind";
        if (packedInflections) {
            String sql = "WITH matched AS (" + source + ", f.spellings FROM inflection_prefixes p"
                    + " JOIN inflection_forms f ON f.entry=p.entry"
                    + " JOIN variants v ON v.entry=p.entry WHERE p.prefix=?) "
                    + MATCH_FIELDS + ",m.spellings" + MATCH_JOIN;
            readMatches(out, sql, Collections.singletonList(PackedInflections.prefix(key)), signal, key, false);
        } else {
            String sql = "WITH matched AS (" + source + " FROM inflections f"
                    + " JOIN variants v ON v.entry=f.entry WHERE f.key=?) " + MATCH_COLUMNS;
            readMatches(out, sql, Collections.singletonList(key), signal);
        }
    }

    private void queryJapanese(RankedMatches out, Map<String, Integer> readings, boolean exactOnly,
                               CancellationSignal signal) {
        if (readings.isEmpty()) return;
        ScriptPostings table = scripts;
        if (table != null) {
            long[] hits = table.japanese(readings, exactOnly, signal);
            if (hits != null) {
                readGrouped(packedRows, out, hits, signal);
                return;
            }
        }
        queryHanja(out, readings, Source.JAPANESE, exactOnly, signal);
    }

    private void queryHanja(RankedMatches out, Map<String, Integer> readings, Source source, boolean exactOnly,
                            CancellationSignal signal) {
        if (readings.isEmpty()) return;
        List<String> args = new ArrayList<>();
        readings.forEach((key, quality) -> {
            args.add(key);
            args.add(Integer.toString(quality));
        });
        String rows = android.text.TextUtils.join(",", Collections.nCopies(readings.size(), "(?,?)"));
        String keyCondition = exactOnly ? "k.key=i.key"
                : "k.key IN (i.key,i.key||char(57344),char(57344)||i.key,char(57344)||i.key||char(57344))";
        String quality = "CAST(i.quality AS INTEGER)";
        if (!exactOnly) quality = "(" + quality + "/4)*4+max(" + quality + "%4,"
                + "CASE WHEN k.key=i.key THEN 0 WHEN substr(k.key,1,1)<>char(57344) THEN 1"
                + " WHEN substr(k.key,-1)=char(57344) THEN 2 ELSE 3 END)";
        boolean pinyin = source == Source.PINYIN;
        String sql = "WITH inputs(key,quality) AS (VALUES " + rows + "), matched AS (SELECT k.entry,k.variant,"
                + source.ordinal() + " AS kind, " + (pinyin ? quality : "MIN(" + quality + ")") + " AS quality"
                + (pinyin ? ", k.key AS origin_key" : "")
                + " FROM inputs i CROSS JOIN lookup k ON k.kind=" + Source.HANJA.ordinal() + " AND " + keyCondition
                + (pinyin ? " AND k.weight=0" : " GROUP BY k.entry,k.variant")
                + ") " + MATCH_FIELDS + (pinyin ? ",m.origin_key" : "") + MATCH_JOIN;
        readMatches(out, sql, args, signal, null, pinyin);
    }

    private boolean sharedPinyin() {
        return compactPinyin && hasSpellingIndex && pinyinData != null;
    }

    private void readGrouped(PackedRows packed, RankedMatches ranked, long[] matches, CancellationSignal signal) {
        Source[] sources = Source.values();
        for (long hit : matches) {
            if (signal != null) signal.throwIfCanceled();
            int id = (int)(hit >>> 11), quality = (int)hit & 255;
            int length = packed.length(id), tier = quality/4, pos = quality%4;
            if (ranked.normalWords.isEmpty() && !ranked.canPlace("", length, tier, pos)) continue;
            Candidate item = packed.candidate(id);
            if (ranked.canPlace(item.word(), length, tier, pos))
                ranked.add(item, length, new Quality(tier, pos), sources[(int)(hit >>> 8) & 7]);
        }
    }

    // Keep the SQL batch boundaries: the next length cutoff depends on the
    // candidates already ranked when the preceding batch was flushed.
    private void readOrigins(PinyinPostings memory, PackedRows packed, RankedMatches out,
                             int[] batch, int[] qualities, int size, CancellationSignal signal) {
        if (size == 0) return;
        if (packed == null) {
            Map<String, Integer> keys = new LinkedHashMap<>();
            for (int i = 0; i < size; i++) keys.put(memory.key(batch[i]), qualities[i]);
            queryHanja(out, keys, Source.PINYIN, true, signal);
            return;
        }
        for (int i = 0; i < size; i++) {
            int row = batch[i], tier = qualities[i]/4, pos = qualities[i]%4;
            for (int j = memory.begin(row); j < memory.begin(row+1); j++) {
                if (signal != null) signal.throwIfCanceled();
                int id = memory.id(j), length = packed.length(id);
                if (out.normalWords.isEmpty() && !out.canPlace("", length, tier, pos)) continue;
                Candidate item = packed.candidate(id);
                if (out.canPlace(item.word(), length, tier, pos)
                        && matchesPinyinOrigin(item.word(), item.segments(), memory.key(row)))
                    out.add(item, length, new Quality(tier, pos), Source.PINYIN);
            }
        }
    }

    private void readPinyinPostings(PinyinPostings memory, RankedMatches out, FuzzyRules.Needle needle,
                                    boolean exactOnly, CancellationSignal signal) {
        int n = needle.text().length();
        boolean ordered = needle.edits() == 0;
        boolean single = ordered && n == 1 && (exactOnly || !out.canPlace("", 2, 0, 1));
        int previous = -1, matches = 0;
        PackedRows packed = packedRows;
        int[] batch = new int[160], qualities = new int[160];
        int size = 0;
        int[] rows = memory.rows(needle.text(), ordered);
        byte[] page = memory.page(needle, exactOnly, rows.length);
        for (int at = 0; at < rows.length; at++) {
            int row = rows[at];
            if (signal != null) signal.throwIfCanceled();
            int length = memory.length(row);
            if (single && length > 1) break;
            if (exactOnly && length > n) continue;
            if (size != 0 && (size == 160 || (ordered && length != previous))) {
                readOrigins(memory, packed, out, batch, qualities, size, signal);
                size = 0;
            }
            if (ordered && !out.canPlace("", length, 0, length > n ? 1 : 0)) break;
            previous = length;
            boolean needExact = exactOnly || ordered && !out.canPlace("", length, 0, 1);
            int cached = page == null ? 0 : page[at];
            if (needExact) {
                if ((cached & 48) == 0) {
                    cached |= pinyinData.couldReadExactly(memory.key(row), needle.text()) ? 16 : 32;
                    if (page != null) page[at] = (byte)cached;
                }
                if ((cached & 32) != 0) continue;
            }
            int position = (cached & 15) - 1;
            if (position < 0) {
                position = memory.position(row, needle, exactOnly);
                if (page != null) page[at] = (byte)(cached | (position + 1));
            }
            if (position == 4) continue;
            batch[size] = row;
            qualities[size++] = needle.edits() * 4 + position;
            if (!ordered && ++matches == 32) break;
        }
        readOrigins(memory, packed, out, batch, qualities, size, signal);
    }

    private void querySharedPinyin(RankedMatches out, FuzzyRules.Needle needle, boolean exactOnly,
                                   CancellationSignal signal) {
        String text = needle.text();
        if (text.length() > 160 || !FuzzyRules.asciiWord(text)) return;
        PinyinFilter filter = pinyinFilter;
        if (filter != null && !filter.possible(needle, false)) return;
        PinyinPostings memory = readingsIndex;
        if (memory != null) {
            readPinyinPostings(memory, out, needle, exactOnly, signal);
            return;
        }
        String grams = FuzzyLookup.sharedPinyinTerms(text);
        String length = "length(trim(s.key,char(57344)))";
        String sql = "SELECT s.key," + length + " FROM spelling_grams CROSS JOIN spelling_keys s"
                + " ON s.id=spelling_grams.docid WHERE s.kind=" + Source.HANJA.ordinal()
                + " AND spelling_grams MATCH ?";
        if (exactOnly) sql += " AND " + length + "<=" + text.length();
        if (needle.edits() == 0) sql += " ORDER BY 2,s.id";
        // The ranking cutoff can only tighten as we visit more keys. No longer
        // origin can be exact for one letter or outrank this one-syllable page.
        if (shortIndexReady && text.length() == 1 && needle.edits() == 0
                && (exactOnly || !out.canPlace("", 2, 0, 1))) {
            sql = "SELECT key,1 FROM short_pinyin_v1 WHERE letter=? ORDER BY id";
            grams = text;
        }
        int matches = 0;
        int previousLength = 0;
        Map<String, Integer> batch = new LinkedHashMap<>();
        try (Cursor c = db.rawQuery(sql, new String[]{grams}, signal)) {
            while (c.moveToNext()) {
                if (signal != null) signal.throwIfCanceled();
                int minimumSyllables = c.getInt(1);
                if (!batch.isEmpty() && (batch.size() == 160 || (needle.edits() == 0 && minimumSyllables != previousLength))) {
                    queryHanja(out, batch, Source.PINYIN, true, signal);
                    batch.clear();
                }
                // Every aligned ideograph contributes at least one pinyin letter.
                // Longer origins cannot be exact and may use the prefix cutoff.
                // We traverse nondecreasing origin length, so this bound is monotonic.
                int bestPosition = minimumSyllables > text.length() ? 1 : 0;
                if (needle.edits() == 0 && !out.canPlace("", minimumSyllables, 0, bestPosition)) break;
                previousLength = minimumSyllables;
                String key = c.getString(0);
                boolean needExact = exactOnly || needle.edits() == 0
                        && !out.canPlace("", minimumSyllables, 0, 1);
                // Skip costly transcription permutations for keys that could
                // only improve the list via an exact match but cannot form one.
                if (needExact && !pinyinData.couldReadExactly(key, text)) continue;
                int best = 4;
                for (String spelling : pinyinData.scopedReadings(key)) {
                    int offset = spelling.indexOf(text);
                    if (offset < 0 || needle.unfinished() && offset != 0) continue;
                    int position = offset == 0
                            ? (spelling.equals(text) && !needle.unfinished() ? 0 : 1)
                            : (offset + text.length() == spelling.length() ? 3 : 2);
                    best = Math.min(best, position);
                }
                if (best == 4 || exactOnly && best != 0) continue;
                batch.put(key, needle.edits() * 4 + best);
                if (needle.edits() > 0 && ++matches == 32) break;
            }
        }
        queryHanja(out, batch, Source.PINYIN, true, signal);
    }

    private void query(RankedMatches out, List<Key> inputs, boolean exactOnly, CancellationSignal signal) {
        if (shortIndexReady && !exactOnly && inputs.stream().allMatch(k -> k.text().length() < 3)
                && inputs.stream().anyMatch(k -> k.text().length() == 1)) {
            RankedMatches page = new RankedMatches(out.limit, out.normalWords);
            page.ordered.addAll(out.ordered);
            page.visible.putAll(out.visible);
            System.arraycopy(out.possible, 0, page.possible, 0, page.possible.length);
            query(page, inputs, false, signal, true);
            // All exact keys were included, even long words. Skip the large
            // prefix scan only if no omitted result can enter the bounded list.
            if (!page.canPlace("", 2, 0, 1)) {
                out.ordered.clear();
                out.visible.clear();
                out.ordered.addAll(page.ordered);
                out.visible.putAll(page.visible);
                out.cutoff = null;
                System.arraycopy(page.possible, 0, out.possible, 0, out.possible.length);
                return;
            }
        }
        query(out, inputs, exactOnly, signal, false);
    }

    private void query(RankedMatches out, List<Key> inputs, boolean exactOnly, CancellationSignal signal,
                       boolean shortOnly) {
        List<String> args = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        RomanPostings ready = aliases;
        if (ready != null) {
            long[] result = ready.lookup(inputs, exactOnly, shortOnly, signal);
            if (result != null) {
                readPostings(ready, result, out, signal);
                return;
            }
        }
        ScriptPostings table = scripts;
        if (table != null && inputs.size() == 1) {
            long[] hits = table.direct(inputs.get(0), exactOnly, shortOnly, packedRows, signal);
            if (hits != null) {
                readGrouped(packedRows, out, hits, signal);
                return;
            }
        }
        List<Key> probes = new ArrayList<>(inputs);
        if (compactPinyin && !sharedPinyin()) {
            for (Key input : inputs) if (input.source() == Source.PINYIN)
                probes.add(new Key(Source.PINYIN_PREVIEW, input.text()));
        }
        for (Key input : probes) {
            String kind = Integer.toString(input.source().ordinal()), needle = input.text();
            // Short roman needles like "a"/"eu" must not infix-match letter names
            // (ssanggiyeok, nieun, …) or half the dictionary.
            boolean shortNeedle = needle.length() < 3;
            String terms = hasSpellingIndex && !exactOnly && !shortNeedle
                    ? FuzzyLookup.containsTerms(input.source().ordinal(), needle) : "";
            if (shortOnly) {
                sources.add("SELECT k.entry,k.variant,k.kind,k.key,? AS needle FROM lookup k WHERE k.kind=? AND k.key=?");
                Collections.addAll(args, needle, kind, needle);
                sources.add("SELECT k.entry,k.variant,k.kind,k.key,? AS needle FROM short_lookup_v1 k"
                        + " WHERE k.kind=? AND k.key>? AND k.key<? AND instr(k.key,?)=1");
                Collections.addAll(args, needle, kind, needle, prefixEnd(needle), needle);
            } else if ((spellingPending || shortNeedle || terms.isEmpty()) && !exactOnly) {
                // Prefix scan only: typing starts at the beginning of a romanization key.
                sources.add("SELECT k.entry,k.variant,k.kind,k.key,? AS needle FROM lookup k"
                        + " WHERE k.kind=? AND k.key>=? AND k.key<? AND instr(k.key,?)=1");
                Collections.addAll(args, needle, kind, needle, prefixEnd(needle), needle);
            } else if (terms.isEmpty()) {
                sources.add("SELECT k.entry,k.variant,k.kind,k.key,? AS needle FROM lookup k WHERE k.kind=? AND k.key=?");
                Collections.addAll(args, needle, kind, needle);
            } else {
                // An exact hit belongs to the base index even when fuzzy postings omit it.
                sources.add("SELECT k.entry,k.variant,k.kind,k.key,? AS needle FROM lookup k"
                        + " WHERE k.kind=? AND k.key=?");
                Collections.addAll(args, needle, kind, needle);
                sources.add("SELECT k.entry,k.variant,k.kind,k.key,? AS needle"
                        + " FROM spelling_grams CROSS JOIN spelling_keys s ON s.id=spelling_grams.docid"
                        + " CROSS JOIN lookup k ON k.kind=s.kind AND k.key=s.key"
                        + " WHERE spelling_grams MATCH ? AND s.kind=? AND s.key<>? AND instr(s.key,?)>0");
                Collections.addAll(args, needle, terms, kind, needle, needle);
            }
        }
        String positions = exactOnly ? "0" : "CASE WHEN key=needle THEN 0"
                + " WHEN instr(key,needle)=1 THEN 1"
                + " WHEN instr(key,needle)+length(needle)-1=length(key) THEN 3 ELSE 2 END";
        String sql = "WITH probes AS (" + android.text.TextUtils.join(" UNION ALL ", sources)
                + "), matched AS (SELECT entry,variant,CASE WHEN kind=" + Source.PINYIN_PREVIEW.ordinal()
                + " THEN " + Source.PINYIN.ordinal() + " ELSE kind END AS kind,MIN(" + positions + ") AS quality"
                + " FROM probes GROUP BY entry,variant,kind) " + MATCH_COLUMNS;
        readMatches(out, sql, args, signal);
    }

    // The store serializes readers. Cache only fully decoded immutable main
    // dictionary rows, never ranks, partial queries, or personal entries.
    private void readPostings(RomanPostings table, long[] rows, RankedMatches out, CancellationSignal signal) {
        Source[] channels = Source.values();
        for (int i = 0; i < rows.length; i++) {
            if (signal != null) signal.throwIfCanceled();
            long hit = rows[i];
            int position = (int)hit & 3;
            if (!out.canPlace("", table.length(hit), 0, position)) continue;
            long key = hit >>> 4;
            PackedRows packed = packedRows;
            Candidate item = packed == null ? hydrated.get(key) : packed.candidate((int)key);
            if (item == null) {
                // Batch the next eligible items. Sorting and de-duplication have
                // already taken place, so a single group can have several channels.
                List<String> ids = new ArrayList<>();
                long previous = -1;
                for (int j = i; j < rows.length && ids.size() < 64; j++) {
                    long next = rows[j];
                    long entry = next >>> 12;
                    if (entry == previous || !out.canPlace("", table.length(next), 0, (int)next & 3)
                            || hydrated.containsKey(next >>> 4)) continue;
                    ids.add(Long.toString(entry));
                    previous = entry;
                }
                String sql = "SELECT w.id,v.variant,w.word,w.pos,w.homonym,w.target,w.language,"
                        + "w.definition,w.native_status,v.segments,0,0,w.forms FROM words w"
                        + " JOIN variants v ON v.entry=w.id WHERE w.id IN ("
                        + android.text.TextUtils.join(",", Collections.nCopies(ids.size(), "?")) + ")";
                try (Cursor c = db.rawQuery(sql, ids.toArray(new String[0]), signal)) {
                    while (c.moveToNext()) {
                        long decoded = (c.getLong(0) << 8) | c.getInt(1);
                        Candidate candidate = decodeCandidate(c, c.getString(2), decodeSegments(c.getString(9)));
                        hydrated.put(decoded, candidate);
                        if (decoded == key) item = candidate;
                    }
                }
                if (item == null) throw new IllegalStateException("Missing dictionary variant");
            }
            out.add(item, syllables(item.word()), new Quality(0, position), channels[(int)(hit >>> 2) & 3]);
        }
    }

    private static String prefixEnd(String prefix) {
        int last = prefix.codePointBefore(prefix.length());
        if (last == Character.MAX_CODE_POINT) return prefix + "\uFFFF";
        return prefix.substring(0, prefix.length() - Character.charCount(last))
                + new String(Character.toChars(last == 0xD7FF ? 0xE000 : last + 1));
    }

    private void readMatches(RankedMatches out, String sql, List<String> args, CancellationSignal signal) {
        readMatches(out, sql, args, signal, null, false);
    }

    private void readMatches(RankedMatches out, String sql, List<String> args, CancellationSignal signal,
                             String inflectionKey, boolean verifyPinyinOrigin) {
        Source[] sources = Source.values();
        try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]), signal)) {
            while (c.moveToNext()) {
                if (signal != null) signal.throwIfCanceled();
                String word = c.getString(2);
                int length = syllables(word), quality = c.getInt(10);
                if (!out.canPlace(word, length, quality / 4, quality % 4)) continue;
                if (inflectionKey != null && !PackedInflections.matches(c.getBlob(13), inflectionKey)) continue;
                List<Origin.Segment> segments = decodeSegments(c.getString(9));
                if (verifyPinyinOrigin && !matchesPinyinOrigin(word, segments, c.getString(13))) continue;
                Candidate candidate = decodeCandidate(c, word, segments);
                out.add(candidate, length, new Quality(quality / 4, quality % 4), sources[c.getInt(11)]);
            }
        }
    }

    private static Candidate decodeCandidate(Cursor c, String word, List<Origin.Segment> segments) {
        return new Candidate(c.getLong(0), c.getInt(1), word,
                c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7),
                c.getString(8), segments,
                BuiltinPredicates.find(word) == null ? Collections.emptyList() : decodeForms(c.getString(12)));
    }

    private static boolean matchesPinyinOrigin(String word, List<Origin.Segment> segments, String key) {
        if (segments.size() != 1) return false;
        Origin.Segment segment = segments.get(0);
        return segment.kind() == Origin.Kind.HANJA
                && scope(word, segment.start(), segment.end()).apply(segment.spelling()).equals(key);
    }

    static List<Origin.Segment> decodeSegments(String json) {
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

    static List<String> decodeForms(String json) {
        try {
            JSONArray items = new JSONArray(json);
            List<String> forms = new ArrayList<>();
            for (int i = 0; i < items.length(); i++) forms.add(items.getString(i));
            return Collections.unmodifiableList(forms);
        } catch (JSONException e) {
            throw new IllegalStateException("词典索引的活用数据损坏", e);
        }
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
        return details(candidate, true);
    }

    List<Detail> details(Candidate candidate, boolean ownEntry) {
        Set<Long> entries = new LinkedHashSet<>();
        if (ownEntry) entries.add(candidate.entryId());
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
