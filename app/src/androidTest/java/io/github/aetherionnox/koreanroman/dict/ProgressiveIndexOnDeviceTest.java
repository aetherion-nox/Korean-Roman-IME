package io.github.aetherionnox.koreanroman.dict;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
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
                zip.putNextEntry(new ZipEntry("dictionary.json"));
                write(zip, "{\"LexicalResource\":{\"Lexicon\":{\"LexicalEntry\":[");
                entry(zip, 1, "컴퓨터", "computer");
                for (int i = 0; i < 6000; i++) {
                    write(zip, ",");
                    entry(zip, i + 2, "검" + (char) ('가' + i) + "색", "검색");
                }
                write(zip, "]}}}");
            }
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
                DictionaryIndex.buildSpelling(index, (stage, processed, percent) -> {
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
            DictionaryIndex.buildSpelling(index, (stage, processed, percent) -> {
                if (percent >= 0) progress.add(processed);
            });
            assertFalse(progress.isEmpty());
            assertEquals(checkpoint[0], progress.get(0).intValue());
            assertTrue(progress.get(progress.size() - 1) > checkpoint[0]);
            try (DictionaryIndex ready = new DictionaryIndex(index)) {
                assertFalse(ready.spellingPending());
                assertEquals("컴퓨터", find(ready, "puter").get(0).candidate().word());
                assertTrue(ready.searchFuzzy("kompyuter", Romanizer.Scheme.RR2000,
                        false, false, true, FuzzyConfig.DEFAULT, java.util.Collections.emptyList(), null).stream()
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

    private static List<DictionaryIndex.Match> find(DictionaryIndex dictionary, String key) {
        return dictionary.search(key, Romanizer.Scheme.RR2000, false, false, true,
                false, FuzzyConfig.DEFAULT, null);
    }

    private static void entry(ZipOutputStream zip, int id, String word, String origin) throws Exception {
        write(zip, "{\"val\":\"" + id + "\",\"Lemma\":{\"feat\":{\"att\":\"writtenForm\",\"val\":\"" + word
                + "\"}},\"feat\":[{\"att\":\"origin\",\"val\":\"" + origin + "\"}]}");
    }

    private static void write(ZipOutputStream zip, String text) throws Exception {
        zip.write(text.getBytes(StandardCharsets.UTF_8));
    }
}
