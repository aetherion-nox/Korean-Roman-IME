package io.github.aetherionnox.koreanroman.dict;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.util.SparseArray;

import io.github.aetherionnox.koreanroman.core.Hangul;
import io.github.aetherionnox.koreanroman.core.Origin;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

final class CustomDictionary implements AutoCloseable {
    // Bump the second component when a shared key generator or validation rule changes.
    private static final int INDEX_VERSION = DictionaryIndex.VERSION * 1000 + 2;
    private final SQLiteDatabase db;
    private final Context context;
    private final int indexVersion;
    private Pinyin pinyin;
    private boolean pinyinLoaded;
    private SparseArray<String> readings;
    private final CustomEntryValidator validator;
    final DictionaryIndex index;
    volatile int count;

    CustomDictionary(Context context, File file) throws IOException {
        this.context = context.getApplicationContext();
        indexVersion = INDEX_VERSION * 4 + (hasAsset("unihan-pinyin.tsv") ? 1 : 0)
                + (hasAsset("unihan-korean.tsv") ? 2 : 0);
        validator = new CustomEntryValidator(cp -> {
            if (readings == null) readings = readKoreanReadings(this.context);
            return readings.get(cp);
        });
        db = DictionaryIndex.openWriter(file);
        try {
            prepare();
            index = new DictionaryIndex(file);
        } catch (RuntimeException failure) {
            db.close();
            throw failure;
        }
    }

    private boolean hasAsset(String name) {
        try (var ignored = context.getAssets().open(name)) {
            return true;
        } catch (IOException missing) {
            return false;
        }
    }

    private Pinyin pinyin() {
        if (!pinyinLoaded) {
            try {
                pinyin = new Pinyin(context);
            } catch (IOException missing) {
                android.util.Log.w("RomanIME", "Could not load pinyin data", missing);
            }
            pinyinLoaded = true;
        }
        return pinyin;
    }

    private static SparseArray<String> readKoreanReadings(Context context) {
        SparseArray<String> map = new SparseArray<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open("unihan-korean.tsv"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab > 0) map.put(Integer.parseInt(line.substring(0, tab), 16), line.substring(tab + 1));
            }
        } catch (IOException missing) {
            android.util.Log.w("RomanIME", "Could not load Sino-Korean readings", missing);
        }
        return map;
    }

    private boolean hasExplicitPos() {
        try (Cursor columns = db.rawQuery("PRAGMA table_info(personal_entries)", null)) {
            while (columns.moveToNext()) if (columns.getString(1).equals("explicit_pos")) return true;
            return false;
        }
    }

    private void prepare() {
        db.beginTransactionNonExclusive();
        try {
            db.execSQL("CREATE TABLE IF NOT EXISTS personal_entries (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + " prototype TEXT NOT NULL, origin TEXT NOT NULL, definition TEXT NOT NULL,"
                    + " pos TEXT NOT NULL, explicit_pos TEXT NOT NULL DEFAULT '', UNIQUE(prototype,origin,definition,explicit_pos))");
            if (!hasExplicitPos()) {
                db.execSQL("ALTER TABLE personal_entries RENAME TO legacy_personal_entries");
                db.execSQL("CREATE TABLE personal_entries (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                        + " prototype TEXT NOT NULL, origin TEXT NOT NULL, definition TEXT NOT NULL,"
                        + " pos TEXT NOT NULL, explicit_pos TEXT NOT NULL DEFAULT '',"
                        + " UNIQUE(prototype,origin,definition,explicit_pos))");
                db.execSQL("INSERT INTO personal_entries(id,prototype,origin,definition,pos)"
                        + " SELECT id,prototype,origin,definition,pos FROM legacy_personal_entries");
                db.execSQL("DROP TABLE legacy_personal_entries");
            }
            db.execSQL("CREATE TABLE IF NOT EXISTS personal_version (version INTEGER NOT NULL)");
            long version = DatabaseUtils.longForQuery(db, "SELECT coalesce(max(version),0) FROM personal_version", null);
            if (version != indexVersion || db.getVersion() != DictionaryIndex.VERSION) {
                DictionaryIndex.dropDerivedSchema(db);
                DictionaryIndex.createBaseSchema(db, "personal", true);
                db.execSQL("CREATE INDEX lookup_entry ON lookup (entry)");
                db.execSQL("CREATE INDEX component_entry ON components (entry)");
                FuzzyLookup.prepareCustom(db);
                DictionaryIndex.prepareInflections(db);
                db.execSQL("CREATE INDEX inflections_entry ON inflections(entry)");
                try (Cursor entries = db.rawQuery(
                        "SELECT id,prototype,origin,definition,explicit_pos,pos FROM personal_entries ORDER BY id", null)) {
                    while (entries.moveToNext()) {
                        DictionaryStore.CustomEntry entry = read(entries);
                        CustomEntryValidator.Checked checked = validator.check(
                                entry.prototype(), entry.origin(), entry.definition());
                        if (!checked.error().isEmpty()) {
                            // Preserve the user's text after a rule update, but remove invalid origin aliases.
                            checked = new CustomEntryValidator.Checked(entry.prototype(), entry.origin(),
                                    entry.definition(), "", Collections.emptyList(), "", "");
                        }
                        index(entry.id(), checked, entries.getString(5));
                    }
                }
                db.execSQL("DELETE FROM personal_version");
                db.execSQL("INSERT INTO personal_version VALUES (?)", new Object[]{indexVersion});
            }
            count = (int) DatabaseUtils.longForQuery(db, "SELECT count(*) FROM personal_entries", null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized List<DictionaryStore.CustomEntry> list(String search, int offset, int limit) {
        String query = "SELECT id,prototype,origin,definition,explicit_pos FROM personal_entries";
        String[] args;
        if (search.isEmpty()) args = new String[]{Integer.toString(limit), Integer.toString(offset)};
        else {
            query += " WHERE instr(prototype,?)>0 OR instr(lower(origin),lower(?))>0"
                    + " OR instr(lower(definition),lower(?))>0";
            args = new String[]{search, search, search, Integer.toString(limit), Integer.toString(offset)};
        }
        List<DictionaryStore.CustomEntry> rows = new ArrayList<>();
        try (Cursor entries = db.rawQuery(query + " ORDER BY prototype,origin,id LIMIT ? OFFSET ?", args)) {
            while (entries.moveToNext()) rows.add(read(entries));
        }
        return rows;
    }

    synchronized DictionaryStore.CustomResult save(long id, String prototype, String origin, String definition,
                                                     boolean allowWarning, Function<String, String> inferPos) {
        return save(id, prototype, origin, definition, "", allowWarning, inferPos);
    }

    synchronized DictionaryStore.CustomResult save(long id, String prototype, String origin, String definition,
                                                     String explicitPos, boolean allowWarning, Function<String, String> inferPos) {
        String supplied = java.text.Normalizer.normalize(explicitPos.trim(), java.text.Normalizer.Form.NFC);
        if (supplied.length() > 80 || supplied.matches("(?s).*[<>\\p{Cc}].*"))
            return new DictionaryStore.CustomResult(false, "词性须为 80 字以内的文本", "");
        CustomEntryValidator.Checked checked = validator.check(prototype, origin, definition);
        if (!checked.error().isEmpty()) return new DictionaryStore.CustomResult(false, checked.error(), "");
        if (!checked.warning().isEmpty() && !allowWarning)
            return new DictionaryStore.CustomResult(false, "", checked.warning());
        String pos = supplied.isEmpty() ? inferPos.apply(DictionaryIndex.surface(checked.prototype())) : supplied;
        int delta = 0;
        db.beginTransactionNonExclusive();
        try {
            try (Cursor duplicate = db.rawQuery("SELECT id FROM personal_entries"
                    + " WHERE prototype=? AND origin=? AND definition=? AND explicit_pos=?",
                    new String[]{checked.prototype(), checked.origin(), checked.definition(), supplied})) {
                if (duplicate.moveToFirst() && duplicate.getLong(0) != id)
                    return new DictionaryStore.CustomResult(false, "相同的词条已存在", "");
            }
            if (id == 0) {
                try (SQLiteStatement insert = db.compileStatement(
                        "INSERT INTO personal_entries(prototype,origin,definition,pos,explicit_pos) VALUES (?,?,?,?,?)")) {
                    insert.bindString(1, checked.prototype());
                    insert.bindString(2, checked.origin());
                    insert.bindString(3, checked.definition());
                    insert.bindString(4, pos);
                    insert.bindString(5, supplied);
                    id = insert.executeInsert();
                }
                delta = 1;
            } else {
                try (SQLiteStatement update = db.compileStatement(
                        "UPDATE personal_entries SET prototype=?,origin=?,definition=?,pos=?,explicit_pos=? WHERE id=?")) {
                    update.bindString(1, checked.prototype());
                    update.bindString(2, checked.origin());
                    update.bindString(3, checked.definition());
                    update.bindString(4, pos);
                    update.bindString(5, supplied);
                    update.bindLong(6, id);
                    if (update.executeUpdateDelete() == 0)
                        return new DictionaryStore.CustomResult(false, "找不到该词条", "");
                }
                removeIndex(indexId(id));
            }
            index(id, checked, pos);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        count += delta;
        return new DictionaryStore.CustomResult(true, "", "");
    }

    synchronized boolean delete(long id) {
        db.beginTransactionNonExclusive();
        try {
            try (SQLiteStatement delete = db.compileStatement("DELETE FROM personal_entries WHERE id=?")) {
                delete.bindLong(1, id);
                if (delete.executeUpdateDelete() == 0) return false;
            }
            removeIndex(indexId(id));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        count--;
        return true;
    }

    private static int indexId(long userId) {
        if (userId < 1 || userId > Integer.MAX_VALUE) throw new IllegalStateException("Invalid personal entry ID");
        return -(int) userId;
    }

    private void removeIndex(int id) {
        List<DictionaryIndex.Key> released = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT DISTINCT kind,key FROM lookup WHERE entry=?",
                new String[]{Integer.toString(id)})) {
            DictionaryIndex.Source[] kinds = DictionaryIndex.Source.values();
            while (c.moveToNext()) released.add(new DictionaryIndex.Key(kinds[c.getInt(0)], c.getString(1)));
        }
        Object[] args = {id};
        db.execSQL("DELETE FROM lookup WHERE entry=?", args);
        db.execSQL("DELETE FROM variants WHERE entry=?", args);
        db.execSQL("DELETE FROM components WHERE entry=?", args);
        db.execSQL("DELETE FROM words WHERE id=?", args);
        db.execSQL("DELETE FROM inflections WHERE entry=?", args);
        for (DictionaryIndex.Key key : released)
            FuzzyLookup.removeCustomKeyIfUnused(db, key.source().ordinal(), key.text());
    }

    private void index(long id, CustomEntryValidator.Checked checked, String pos) {
        boolean nativeWord = checked.indexOrigin().equals(DictionaryIndex.surface(checked.prototype()));
        List<DictionarySources.Sense> senses = checked.definition().isEmpty() ? Collections.emptyList()
                : Collections.singletonList(new DictionarySources.Sense("", checked.definition()));
        DictionarySources.Word row = new DictionarySources.Word("personal:" + id, "", checked.prototype(),
                "", pos, "", Collections.singletonList(checked.origin()), "", nativeWord ? "고유어" : "",
                senses, Collections.emptyList(), Collections.emptyList());
        DictionaryIndex.putCustom(db, row, indexId(id), checked.segments().isEmpty() ? null : pinyin(), checked);
        FuzzyLookup.addCustomKeys(db, indexId(id));
        DictionaryIndex.indexInflections(db, indexId(id), DictionaryIndex.surface(checked.prototype()),
                pos, Collections.emptyList());
    }

    static String conservativePos(String word) {
        if (!word.chars().allMatch(Hangul::isSyllable) || word.length() < 2) return "";
        var builtin = io.github.aetherionnox.koreanroman.core.BuiltinPredicates.find(word);
        if (builtin != null) return builtin.pos();
        if (word.endsWith("스럽다") || word.endsWith("답다") || word.endsWith("롭다")
                || word.matches("크다|작다|좋다|나쁘다|덥다|춥다|어렵다|쉽다|예쁘다|아프다|기쁘다|슬프다|파랗다|하얗다|빨갛다"))
            return "형용사";
        if (word.endsWith("하다") || word.endsWith("되다") || word.endsWith("시키다")
                || word.matches("하다|되다|가다|오다|먹다|마시다|자다|일어나다|보다|듣다|읽다|쓰다|말다|걷다|돕다|부르다|짓다|알다|모르다"))
            return "동사";
        return "";
    }

    synchronized JSONObject exportJson() throws JSONException {
        JSONArray entries = new JSONArray();
        try (Cursor rows = db.rawQuery("SELECT id,prototype,origin,definition,explicit_pos FROM personal_entries ORDER BY id", null)) {
            while (rows.moveToNext()) {
                DictionaryStore.CustomEntry entry = read(rows);
                JSONObject row = new JSONObject().put("prototype", entry.prototype()).put("origin", entry.origin())
                        .put("definition", entry.definition());
                if (!entry.partOfSpeech().isEmpty()) row.put("part_of_speech", entry.partOfSpeech());
                entries.put(row);
            }
        }
        return new JSONObject().put("version", 1).put("entries", entries);
    }

    @Override public synchronized void close() {
        index.close();
        db.close();
    }

    private static DictionaryStore.CustomEntry read(Cursor cursor) {
        return new DictionaryStore.CustomEntry(cursor.getLong(0), cursor.getString(1), cursor.getString(2),
                cursor.getString(3), cursor.getString(4));
    }
}
