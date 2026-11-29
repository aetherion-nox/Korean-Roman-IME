package io.github.aetherionnox.koreanroman.dict;

import android.app.Application;
import android.database.sqlite.SQLiteDatabase;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class CustomDictionaryOnDeviceTest {
    private final Application context = (Application) InstrumentationRegistry.getInstrumentation()
            .getTargetContext().getApplicationContext();

    @Test public void validatesHanjaSuffixesMixedOriginsAndNativeWords() throws Exception {
        File file = File.createTempFile("personal-validation", ".db", context.getCacheDir());
        try (CustomDictionary dictionary = new CustomDictionary(context, file)) {
            for (String[] pair : new String[][]{{" 두통 ", "頭痛"}, {"두통약", "頭痛藥"},
                    {"공부하다", "工夫"}, {"공부하다", "工夫하다"}, {"컴퓨터", "computer"},
                    {"인터넷은행", "Internet銀行"}, {"먹다", "먹다"}, {"여자", "女子"}, {"은행", "銀行"}}) {
                assertTrue(pair[0] + "/" + pair[1], dictionary.save(0, pair[0], pair[1], "",
                        false, CustomDictionary::conservativePos).saved());
            }
            for (String[] pair : new String[][]{{"두통약", "頭痛"}, {"두통", "頭痛藥"},
                    {"두통", "學校"}, {"abc", "學校"}, {"두통", "頭\u0000痛"},
                    {"인터넷두통", "Internet銀行"}}) {
                assertFalse(pair[0] + "/" + pair[1], dictionary.save(0, pair[0], pair[1], "",
                        true, CustomDictionary::conservativePos).error().isEmpty());
            }
            assertFalse(dictionary.save(0, "글", "𠮷", "", false,
                    CustomDictionary::conservativePos).warning().isEmpty());
            assertTrue(dictionary.save(0, "글", "𠮷", "", true, CustomDictionary::conservativePos).saved());
        } finally {
            SQLiteDatabase.deleteDatabase(file);
        }
    }

    @Test public void updatesLookupAndFuzzyPostingsAndRebuildsAfterVersionChange() throws Exception {
        File file = File.createTempFile("personal-migration", ".db", context.getCacheDir());
        try {
            try (CustomDictionary dictionary = new CustomDictionary(context, file)) {
                assertTrue(dictionary.save(0, "컴퓨터", "computer", "one", false,
                        CustomDictionary::conservativePos).saved());
                assertTrue(dictionary.save(0, "컴퓨터", "computer", "two", false,
                        CustomDictionary::conservativePos).saved());
                assertFalse(dictionary.save(0, "컴퓨터", "computer", "one", false,
                        CustomDictionary::conservativePos).saved());
                assertEquals(1, dictionary.index.search("computer", Romanizer.Scheme.RR2000, false,
                        false, true, true, FuzzyConfig.DEFAULT, null, null).size());
                assertTrue(hasFuzzy(dictionary, "computr"));
                long first = dictionary.list("one", 0, 1).get(0).id();
                assertTrue(dictionary.delete(first));
                assertTrue(hasFuzzy(dictionary, "computr"));
                long second = dictionary.list("two", 0, 1).get(0).id();
                assertTrue(dictionary.save(second, "서비스", "service", "two", false,
                        CustomDictionary::conservativePos).saved());
                assertFalse(hasFuzzy(dictionary, "computr"));
            }
            try (SQLiteDatabase db = DictionaryIndex.openWriter(file)) {
                db.execSQL("UPDATE personal_version SET version=0");
                db.execSQL("DELETE FROM lookup");
            }
            try (CustomDictionary dictionary = new CustomDictionary(context, file)) {
                assertEquals(1, dictionary.count);
                assertEquals("서비스", dictionary.list("", 0, 10).get(0).prototype());
                assertTrue(hasFuzzy(dictionary, "servce"));
            }
        } finally {
            SQLiteDatabase.deleteDatabase(file);
        }
    }

    @Test public void customOnlySearchSharesBadgesAndConjugationAndImportsPerEntry() throws Exception {
        File root = new File(context.getCacheDir(), "personal-" + java.util.UUID.randomUUID());
        assertTrue(root.mkdir());
        assertTrue(new File(root, "active").createNewFile()); // Don't install the bundled main dictionary.
        DictionaryStore store = new DictionaryStore(context, root);
        long deadline = SystemClock.elapsedRealtime() + 20000;
        while (!store.state().phase().isEmpty() && SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(20);
        assertEquals("", store.state().error());
        String json = "{\"version\":1,\"entries\":["
                + "{\"prototype\":\"두통\",\"origin\":\"頭痛\"},"
                + "{\"prototype\":\"두통약\",\"origin\":\"頭痛\"},"
                + "{\"prototype\":\"두통\",\"origin\":\"頭痛\"},"
                + "{\"prototype\":\"공부하다\",\"origin\":\"工夫\",\"definition\":\"study\"}]}";
        var report = store.importCustom(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), false);
        assertEquals(2, report.added());
        assertEquals(1, report.duplicates());
        assertEquals(2, report.issues().get(0).row());
        assertTrue(store.hasSearchableWords());
        assertEquals(0, store.state().count());
        var pinyin = store.find("toutong", Romanizer.Scheme.RR2000, false, true, false,
                false, true, store.state().revision(), FuzzyConfig.DEFAULT, null);
        assertEquals(DictionaryStore.PINYIN_BADGE, pinyin.get(0).badges());
        assertTrue(store.find("toutong", Romanizer.Scheme.RR2000, false, false, false,
                false, true, store.state().revision(), FuzzyConfig.DEFAULT, null).isEmpty());
        var korean = store.find("공부하다", Romanizer.Scheme.MOE1959, true, false, false,
                true, store.state().revision());
        var verb = korean.get(0).candidate();
        assertTrue(Conjugator.supports(verb.word(), verb.pos()));
        assertEquals("工夫하다", verb.origin());
        assertEquals("study", store.details(verb, store.state().revision()).get(0).senses().get(0).definition());
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        store.exportCustom(backup);
        assertEquals(2, store.importCustom(new ByteArrayInputStream(backup.toByteArray()), false).duplicates());
    }

    @Test public void matchesMixedHanjaThroughJapaneseWithCorrectBadgeAndPosition() throws Exception {
        File file = File.createTempFile("personal-japanese", ".db", context.getCacheDir());
        File exact = File.createTempFile("personal-jp-exact", ".tsv", context.getCacheDir());
        File folded = File.createTempFile("personal-jp-folded", ".tsv", context.getCacheDir());
        try (CustomDictionary dictionary = new CustomDictionary(context, file)) {
            assertTrue(dictionary.save(0, "인터넷은행", "Internet銀行", "", false,
                    CustomDictionary::conservativePos).saved());
            assertTrue(dictionary.save(0, "시청", "市廳", "", false,
                    CustomDictionary::conservativePos).saved());
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(exact)) {
                out.write("ginkou\t銀行\nshichou\t市廳\n".getBytes(StandardCharsets.UTF_8));
            }
            JapaneseReadings japanese = new JapaneseReadings(exact, folded);
            var mixed = dictionary.index.search("ginkou", Romanizer.Scheme.RR2000, false, false, false,
                    false, FuzzyConfig.OFF, japanese, null).get(0);
            assertEquals("인터넷은행", mixed.candidate().word());
            assertEquals(3, mixed.quality().position());
            assertEquals(DictionaryStore.JAPANESE_BADGE, mixed.badges());
            var alias = dictionary.index.search("sityou", Romanizer.Scheme.RR2000, false, false, false,
                    true, FuzzyConfig.OFF, japanese, null).get(0);
            assertEquals(0, alias.quality().tier());
            assertEquals(DictionaryStore.JAPANESE_BADGE, alias.badges());
        } finally {
            exact.delete();
            folded.delete();
            SQLiteDatabase.deleteDatabase(file);
        }
    }

    @Test public void preservesExplicitPosAndFindsInflectedRomanization() throws Exception {
        File root = new File(context.getCacheDir(), "personal-pos-" + java.util.UUID.randomUUID());
        assertTrue(root.mkdir());
        assertTrue(new File(root, "active").createNewFile());
        DictionaryStore store = new DictionaryStore(context, root);
        String json = "{\"version\":1,\"entries\":[{\"prototype\":\"먹다\",\"origin\":\"먹다\","
                + "\"part_of_speech\":\"verb\"},{\"prototype\":\"덥다\",\"origin\":\"덥다\"}]}";
        assertEquals(2, store.importCustom(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), false).added());
        ByteArrayOutputStream backup = new ByteArrayOutputStream();
        store.exportCustom(backup);
        assertTrue(backup.toString("UTF-8").contains("\"part_of_speech\": \"verb\""));
        for (String[] pair : new String[][]{{"meogeoyo", "먹다"}, {"deowoyo", "덥다"}}) {
            var hits = store.find(pair[0], Romanizer.Scheme.RR2000, true, false, false,
                    true, store.state().revision());
            assertTrue(pair[0], hits.stream().anyMatch(hit -> hit.candidate().word().equals(pair[1])
                    && hit.channels().stream().anyMatch(channel -> channel.channel().equals("INFLECTED"))));
        }
    }

    private static boolean hasFuzzy(CustomDictionary dictionary, String query) {
        return !dictionary.index.searchFuzzy(query, Romanizer.Scheme.RR2000, false, false, true,
                FuzzyConfig.DEFAULT, Collections.emptyList(), null, null).isEmpty();
    }
}
