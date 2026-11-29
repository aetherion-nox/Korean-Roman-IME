package io.github.aetherionnox.koreanroman.dict;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.JsonReader;
import android.util.JsonToken;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class DictionarySources {
    record Position(int member, long row) {}

    record Sense(String number, String definition) {}
    record Word(String key, String target, String headword, String variant, String pos,
                String homonym, List<String> origins, String language, String nativeStatus,
                List<Sense> senses, List<String> forms, List<String> pronunciations) {}

    interface ReadItem {
        void read(JsonReader reader) throws IOException;
    }

    private DictionarySources() {}

    static void zip(File file, Position resume, BiConsumer<Word, Position> insert, BiConsumer<Long, Long> reportBytes) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            List<ZipEntry> members = new ArrayList<>();
            Enumeration<? extends ZipEntry> all = zip.entries();
            while (all.hasMoreElements()) {
                ZipEntry member = all.nextElement();
                if (!member.isDirectory() && member.getName().endsWith(".json")) members.add(member);
            }
            if (members.isEmpty()) throw new IOException("ZIP 中找不到官方词典 JSON");
            members.sort(Comparator.comparing(ZipEntry::getName));
            long total = members.stream().mapToLong(ZipEntry::getSize).sum();
            long completed = 0;
            for (int i = 0; i < members.size(); i++) {
                ZipEntry member = members.get(i);
                long base = completed;
                completed += member.getSize();
                if (i < resume.member()) continue;
                int memberIndex = i;
                long skip = i == resume.member() ? resume.row() : 0;
                try (InputStream bytes = new java.io.FilterInputStream(zip.getInputStream(member)) {
                         private long position = base;
                         @Override public int read(byte[] buffer, int start, int length) throws IOException {
                             int count = in.read(buffer, start, length);
                             if (count > 0) reportBytes.accept(position += count, total);
                             return count;
                         }
                         @Override public int read() throws IOException {
                             int value = in.read();
                             if (value >= 0) reportBytes.accept(++position, total);
                             return value;
                         }
                     };
                     JsonReader reader = new JsonReader(new InputStreamReader(bytes, StandardCharsets.UTF_8))) {
                    int[] count = {0};
                    readField(reader, "LexicalResource", resource -> readField(resource, "Lexicon",
                            lexicon -> readField(lexicon, "LexicalEntry",
                                    entries -> many(entries, item -> {
                                        int row = ++count[0];
                                        if (row <= skip) item.skipValue();
                                        else insert.accept(readWord(item, member.getName() + "#" + row),
                                                new Position(memberIndex, row));
                                    }))));
                    if (count[0] == 0) throw new IOException(member.getName() + " 缺少 LexicalEntry");
                    if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("JSON 存在多余内容");
                }
            }
        }
    }

    private static Word readWord(JsonReader reader, String rowKey) throws IOException {
        Feats feats = new Feats();
        String[] lemma = {"", ""};
        List<Sense> senses = new ArrayList<>();
        Set<String> forms = new LinkedHashSet<>();
        Set<String> pronunciations = new LinkedHashSet<>();
        String target = "";
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "val" -> target = value(reader);
                case "feat" -> feats = readFeats(reader);
                case "Lemma" -> many(reader, lem -> readField(lem, "feat", f -> {
                    Feats values = readFeats(f);
                    if (values.has("writtenForm")) lemma[0] = values.first("writtenForm");
                    if (values.has("variant")) lemma[1] = values.first("variant");
                }));
                case "Sense" -> many(reader, s -> senses.add(readSense(s)));
                case "WordForm" -> many(reader, w -> readWordForm(w, forms, pronunciations));
                default -> reader.skipValue();
            }
        }
        reader.endObject();
        if (lemma[0].trim().isEmpty() || target.isEmpty())
            throw new IOException("词条缺少 writtenForm 或 val · " + rowKey);
        try {
            Long.parseLong(target);
        } catch (NumberFormatException invalid) {
            throw new IOException("词条 val 不是整数 · " + rowKey, invalid);
        }
        String originLanguage = feats.any("originLanguage", "origin_language", "sourceLanguage", "source_language");
        String nativeStatus = feats.any("wordType", "originType", "native", "isNative");
        return new Word(rowKey, target, lemma[0], lemma[1], feats.first("partOfSpeech"),
                homonym(feats.first("homonym_number")), feats.values("origin"), originLanguage,
                nativeStatus, senses, new ArrayList<>(forms), new ArrayList<>(pronunciations));
    }

    private static Sense readSense(JsonReader reader) throws IOException {
        String number = "";
        String definition = "";
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "val" -> number = value(reader);
                case "feat" -> definition = readFeats(reader).first("definition");
                default -> reader.skipValue();
            }
        }
        reader.endObject();
        return new Sense(number, definition);
    }

    private static void readWordForm(JsonReader reader, Set<String> forms, Set<String> pronunciations) throws IOException {
        Feats features = new Feats();
        List<Feats> representations = new ArrayList<>();
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "feat" -> features = readFeats(reader);
                case "FormRepresentation" -> many(reader, r -> readField(r, "feat",
                        f -> representations.add(readFeats(f))));
                default -> reader.skipValue();
            }
        }
        reader.endObject();
        if (features.first("type").startsWith("활용")) {
            add(forms, features.first("writtenForm"));
            for (Feats form : representations) add(forms, form.first("writtenForm"));
        } else if (features.first("type").startsWith("발음")) {
            pronunciations.addAll(features.values("pronunciation"));
            for (Feats form : representations) pronunciations.addAll(form.values("pronunciation"));
        }
    }

    static void sqlite(File file, Position resume, BiConsumer<Word, Position> insert, java.util.function.LongConsumer reportTotal) throws IOException {
        try (SQLiteDatabase source = SQLiteDatabase.openDatabase(file.getPath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS)) {
            if (source.getVersion() > 1) throw new IOException("此词典数据库版本高于标注器 v1 格式");
            if (resume.row() == Long.MIN_VALUE) {
                try (Cursor c = source.rawQuery("PRAGMA quick_check", null)) {
                    if (!c.moveToFirst() || !"ok".equals(c.getString(0)) || c.moveToNext())
                        throw new IOException("词典数据库完整性检查失败");
                }
            }
            long total;
            try (Cursor c = source.rawQuery("SELECT sha256,total_entries FROM import_metadata LIMIT 1", null)) {
                if (!c.moveToFirst() || text(c, 0).isEmpty() || c.getLong(1) <= 0)
                    throw new IOException("找不到标注器的词典导入信息");
                total = c.getLong(1);
            }

            reportTotal.accept(total);
            // Keyset pages keep CursorWindow use bounded and avoid repeated OFFSET scans.
            long before = resume.row();
            while (true) {
                List<DbWord> rows = new ArrayList<>();
                String[] lowerBound = {Long.toString(before)};
                try (Cursor c = source.rawQuery("SELECT id,target_code,written_form,variant,part_of_speech,"
                        + "homonym_number,origin_raw,CASE WHEN raw_json LIKE '%originLanguage%' "
                        + "OR raw_json LIKE '%sourceLanguage%' OR raw_json LIKE '%origin_language%' "
                        + "OR raw_json LIKE '%source_language%' OR raw_json LIKE '%originType%' "
                        + "OR raw_json LIKE '%wordType%' OR raw_json LIKE '%isNative%' THEN raw_json END "
                        + "FROM entries WHERE id>? ORDER BY id LIMIT 1024", lowerBound)) {
                    while (c.moveToNext()) {
                        String language = "";
                        String nativeStatus = "";
                        if (!c.isNull(7)) {
                            try (JsonReader json = new JsonReader(new java.io.StringReader(c.getString(7)))) {
                                Feats extra = new Feats();
                                if (json.peek() == JsonToken.BEGIN_OBJECT) {
                                    readField(json, "feat", f -> extra.all.putAll(readFeats(f).all));
                                }
                                language = extra.any("originLanguage", "origin_language", "sourceLanguage", "source_language");
                                nativeStatus = extra.any("wordType", "originType", "native", "isNative");
                            } catch (IOException | IllegalStateException malformedMetadata) {
                                // SQL columns are authoritative. The optional original payload can vary by source.
                            }
                        }
                        rows.add(new DbWord(c.getLong(0), text(c, 1), text(c, 2), text(c, 3), text(c, 4),
                                homonym(text(c, 5)), text(c, 6), language, nativeStatus));
                    }
                }
                if (rows.isEmpty()) break;
                long last = rows.get(rows.size() - 1).id;
                Map<Long, DbWord> byId = new HashMap<>();
                for (DbWord row : rows) byId.put(row.id, row);
                String[] page = {Long.toString(before), Long.toString(last)};
                try (Cursor c = source.rawQuery("SELECT entry_id,sense_number,definition FROM senses "
                        + "WHERE entry_id>? AND entry_id<=? ORDER BY entry_id,id", page)) {
                    while (c.moveToNext()) {
                        DbWord row = byId.get(c.getLong(0));
                        if (row != null) row.senses.add(new Sense(text(c, 1), text(c, 2)));
                    }
                }
                try (Cursor c = source.rawQuery("SELECT f.entry_id,f.form_type,f.written_form,f.pronunciation,"
                        + "r.written_form,r.pronunciation FROM word_forms f LEFT JOIN form_representations r "
                        + "ON r.word_form_id=f.id WHERE f.entry_id>? AND f.entry_id<=? ORDER BY f.entry_id,f.id,r.id", page)) {
                    while (c.moveToNext()) {
                        DbWord row = byId.get(c.getLong(0));
                        if (row == null) continue;
                        String type = text(c, 1);
                        if (type.startsWith("활용")) {
                            add(row.forms, text(c, 2));
                            add(row.forms, text(c, 4));
                        } else if (type.startsWith("발음")) {
                            add(row.pronunciations, text(c, 3));
                            add(row.pronunciations, text(c, 5));
                        }
                    }
                }
                for (DbWord row : rows) insert.accept(row.word(), new Position(0, row.id));
                before = last;
            }
        }
    }

    private static final class DbWord {
        final long id;
        final String target, headword, variant, pos, homonym, origin, language, nativeStatus;
        final List<Sense> senses = new ArrayList<>();
        final Set<String> forms = new LinkedHashSet<>();
        final Set<String> pronunciations = new LinkedHashSet<>();

        DbWord(long id, String target, String headword, String variant, String pos, String homonym,
               String origin, String language, String nativeStatus) {
            this.id = id;
            this.target = target;
            this.headword = headword;
            this.variant = variant;
            this.pos = pos;
            this.homonym = homonym;
            this.origin = origin;
            this.language = language;
            this.nativeStatus = nativeStatus;
        }

        Word word() {
            return new Word("db:" + id, target, headword, variant, pos, homonym,
                    Collections.singletonList(origin), language, nativeStatus, senses,
                    new ArrayList<>(forms), new ArrayList<>(pronunciations));
        }
    }

    private static void readField(JsonReader reader, String key, ReadItem read) throws IOException {
        reader.beginObject();
        while (reader.hasNext()) {
            if (reader.nextName().equals(key)) read.read(reader);
            else reader.skipValue();
        }
        reader.endObject();
    }

    private static Feats readFeats(JsonReader reader) throws IOException {
        Feats result = new Feats();
        many(reader, item -> {
            String attribute = "";
            String val = "";
            item.beginObject();
            while (item.hasNext()) {
                switch (item.nextName()) {
                    case "att" -> attribute = value(item);
                    case "val" -> val = value(item);
                    default -> item.skipValue();
                }
            }
            item.endObject();
            if (!attribute.isEmpty()) result.all.computeIfAbsent(attribute, k -> new ArrayList<>()).add(val);
        });
        return result;
    }

    private static void many(JsonReader reader, ReadItem item) throws IOException {
        if (reader.peek() == JsonToken.NULL) { reader.nextNull(); return; }
        if (reader.peek() != JsonToken.BEGIN_ARRAY) { item.read(reader); return; }
        reader.beginArray();
        while (reader.hasNext()) item.read(reader);
        reader.endArray();
    }

    private static String value(JsonReader reader) throws IOException {
        switch (reader.peek()) {
            case NUMBER:
            case STRING: return reader.nextString();
            case BOOLEAN: return Boolean.toString(reader.nextBoolean());
            default: reader.skipValue(); return "";
        }
    }

    private static final class Feats {
        final Map<String, List<String>> all = new HashMap<>();
        boolean has(String key) { return all.containsKey(key); }
        List<String> values(String key) { return all.getOrDefault(key, Collections.emptyList()); }
        String first(String key) {
            List<String> values = values(key);
            return values.isEmpty() ? "" : values.get(0);
        }
        String any(String... keys) {
            for (String key : keys) if (!first(key).isEmpty()) return first(key);
            return "";
        }
    }

    private static void add(Set<String> values, String value) { if (!value.isEmpty()) values.add(value); }

    private static String text(Cursor c, int column) { return c.isNull(column) ? "" : c.getString(column); }
    private static String homonym(String value) { return value.equals("0") ? "" : value; }
}
