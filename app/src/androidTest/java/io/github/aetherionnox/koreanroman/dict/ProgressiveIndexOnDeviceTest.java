package io.github.aetherionnox.koreanroman.dict;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Application;
import android.content.Context;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.os.SystemClock;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@RunWith(AndroidJUnit4.class)
public final class ProgressiveIndexOnDeviceTest {
    private static final class InterruptedBuild extends RuntimeException {}

    @Test public void committedWordsAreSearchableAndTheSpellingIndexResumes() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File source = File.createTempFile("progressive-source", ".zip", context.getCacheDir());
        File index = File.createTempFile("progressive-index", ".db", context.getCacheDir());
        var reader = Executors.newSingleThreadExecutor();
        try {
            try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(source))) {
                beginMember(zip, "a.json");
                entry(zip, 1, "컴퓨터", "computer");
                for (int i = 0; i < 999; i++) {
                    write(zip, ",");
                    entry(zip, i + 2, "검" + (char) ('가' + i) + "색", "검색");
                }
                endMember(zip);
                beginMember(zip, "b.json");
                for (int i = 999; i < 6000; i++) {
                    if (i > 999) write(zip, ",");
                    entry(zip, i + 2, "검" + (char) ('가' + i) + "색", "검색");
                }
                endMember(zip);
            }
            assertInterruptedBase(context, index, source, true);
            long start = SystemClock.elapsedRealtime();
            List<Integer> previews = new ArrayList<>();
            int words = DictionaryIndex.build(index, source, true, "test", new Pinyin(context),
                    (stage, processed, percent) -> {}, count -> {
                        previews.add(count);
                        try {
                            assertTrue(reader.submit(() -> {
                                try (DictionaryIndex preview = new DictionaryIndex(index)) {
                                    return preview.spellingPending() && preview.info().words() == count
                                            && !find(preview, "comp").isEmpty();
                                }
                            }).get(15, TimeUnit.SECONDS));
                        } catch (Exception e) {
                            throw new AssertionError("The preview must be readable during the next write batch", e);
                        }
                    });
            assertEquals(java.util.Arrays.asList(2048, 4096), previews);
            assertEquals(6001, words);
            long baseMs = SystemClock.elapsedRealtime() - start;

            int[] checkpoint = {0};
            long fuzzyStart = SystemClock.elapsedRealtime();
            try {
                DictionaryIndex.buildSpelling(index, new Pinyin(context), (stage, processed, percent) -> {
                    if (percent > 0 && processed >= 4096) {
                        checkpoint[0] = processed;
                        throw new InterruptedBuild();
                    }
                });
                fail("Expected at least one spelling checkpoint");
            } catch (InterruptedBuild expected) {
                assertTrue(checkpoint[0] > 0);
            }
            try (DictionaryIndex partial = new DictionaryIndex(index)) {
                assertTrue(partial.spellingPending());
                assertFalse(find(partial, "computer").isEmpty());
                assertTrue(find(partial, "puter").isEmpty());
            }

            List<Integer> progress = new ArrayList<>();
            DictionaryIndex.buildSpelling(index, new Pinyin(context), (stage, processed, percent) -> {
                if (percent >= 0) progress.add(processed);
            });
            assertFalse(progress.isEmpty());
            assertEquals(checkpoint[0], progress.get(0).intValue());
            assertTrue(progress.get(progress.size() - 1) > checkpoint[0]);
            try (DictionaryIndex ready = new DictionaryIndex(index)) {
                assertFalse(ready.spellingPending());
                assertEquals("컴퓨터", find(ready, "puter").get(0).candidate().word());
                assertTrue(ready.searchFuzzy("kompyuter", Romanizer.Scheme.RR2000,
                        false, false, true, FuzzyConfig.DEFAULT, java.util.Collections.emptyList(), null, null).stream()
                        .anyMatch(hit -> hit.candidate().word().equals("컴퓨터")));
            }
            Log.i("RomanDemoTest", "progressive synthetic rows=" + words + " baseMs=" + baseMs
                    + " spellingMs=" + (SystemClock.elapsedRealtime() - fuzzyStart));
        } finally {
            reader.shutdownNow();
            source.delete();
            android.database.sqlite.SQLiteDatabase.deleteDatabase(index);
        }
    }

    @Test public void sqliteImportResumesFromSourceIdWithGaps() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File root = new File(context.getCacheDir(), "resumable-test-" + java.util.UUID.randomUUID());
        File target = new File(root, "dictionary-" + java.util.UUID.randomUUID());
        assertTrue(target.mkdirs());
        File source = new File(target, "source");
        File index = new File(target, "index.db");
        File pending = new File(root, "pending");
        File active = new File(root, "active");
        DictionaryStore reopened = null;
        try {
            try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(source, null)) {
                db.execSQL("CREATE TABLE import_metadata (sha256 TEXT, total_entries INTEGER)");
                db.execSQL("INSERT INTO import_metadata VALUES ('fixture', 2305)");
                db.execSQL("CREATE TABLE entries (id INTEGER PRIMARY KEY, target_code TEXT, written_form TEXT,"
                        + " variant TEXT, part_of_speech TEXT, homonym_number TEXT, origin_raw TEXT, raw_json TEXT)");
                db.execSQL("CREATE TABLE senses (id INTEGER PRIMARY KEY, entry_id INTEGER,"
                        + " sense_number TEXT, definition TEXT)");
                db.execSQL("CREATE TABLE word_forms (id INTEGER PRIMARY KEY, entry_id INTEGER, form_type TEXT,"
                        + " written_form TEXT, pronunciation TEXT)");
                db.execSQL("CREATE TABLE form_representations (id INTEGER PRIMARY KEY, word_form_id INTEGER,"
                        + " written_form TEXT, pronunciation TEXT)");
                db.execSQL("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<2305)"
                        + " INSERT INTO entries SELECT 100+i*3,i,'컴퓨터','','명사','','computer','' FROM n");
                db.execSQL("INSERT INTO senses VALUES (1, 7015, '1', 'last row')");
            }
            assertInterruptedBase(context, index, source, false);
            // Model a new process opening the checkpoint and the existing private source copy.
            try (FileOutputStream out = new FileOutputStream(pending)) {
                out.write(target.getName().getBytes(StandardCharsets.UTF_8));
            }
            reopened = new DictionaryStore((Application) context.getApplicationContext(), root);
            long deadline = SystemClock.elapsedRealtime() + 30_000;
            while (!reopened.state().phase().isEmpty() && SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(40);
            assertEquals("", reopened.state().error());
            assertEquals(2305, reopened.state().count());
            assertEquals(100, reopened.state().percent());
            assertTrue(active.isFile());
            assertFalse(pending.exists());
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(index.getPath(), null, SQLiteDatabase.OPEN_READWRITE)) {
                assertEquals(2305, DatabaseUtils.longForQuery(db, "SELECT count(DISTINCT source_key) FROM words", null));
                assertEquals("db:6247", DatabaseUtils.stringForQuery(db, "SELECT source_key FROM words WHERE id=2049", null));
                assertEquals("last row", DatabaseUtils.stringForQuery(db, "SELECT definition FROM words WHERE id=2305", null));
            }
        } finally {
            if (reopened != null) {
                long deadline = SystemClock.elapsedRealtime() + 10_000;
                while (!reopened.remove() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(40);
                while (target.exists() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(40);
            } else {
                SQLiteDatabase.deleteDatabase(source);
                SQLiteDatabase.deleteDatabase(index);
                target.delete();
            }
            pending.delete();
            active.delete();
            root.delete();
        }
    }

    private static void assertInterruptedBase(Context context, File index, File source, boolean zip) throws Exception {
        try {
            DictionaryIndex.build(index, source, zip, "test", new Pinyin(context), (stage, processed, percent) -> {
                if (processed == 2304) throw new InterruptedBuild();
            }, zip ? processed -> {} : null);
            fail("Expected an interruption after the first checkpoint");
        } catch (InterruptedBuild expected) {
            try (DictionaryIndex partial = new DictionaryIndex(index)) {
                assertEquals(2048, partial.info().words());
            }
        }
    }

    private static void beginMember(ZipOutputStream zip, String member) throws Exception {
        zip.putNextEntry(new ZipEntry(member));
        write(zip, "{\"LexicalResource\":{\"Lexicon\":{\"LexicalEntry\":[");
    }

    private static void endMember(ZipOutputStream zip) throws Exception {
        write(zip, "]}}}");
        zip.closeEntry();
    }

    private static List<DictionaryIndex.Match> find(DictionaryIndex dictionary, String key) {
        return dictionary.search(key, Romanizer.Scheme.RR2000, false, false, true,
                false, FuzzyConfig.DEFAULT, null, null);
    }

    private static void entry(ZipOutputStream zip, int id, String word, String origin) throws Exception {
        write(zip, "{\"val\":\"" + id + "\",\"Lemma\":{\"feat\":{\"att\":\"writtenForm\",\"val\":\"" + word
                + "\"}},\"feat\":[{\"att\":\"origin\",\"val\":\"" + origin + "\"}]}");
    }

    private static void write(ZipOutputStream zip, String text) throws Exception {
        zip.write(text.getBytes(StandardCharsets.UTF_8));
    }
}
