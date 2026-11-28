package io.github.aetherionnox.koreanroman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@RunWith(AndroidJUnit4.class)
public final class DictionaryOnDeviceTest {
    private final DictionaryStore store = DictionaryStore.get(Fixtures.APP);

    @Test public void zipRoundTripPinyinLoanSensesAndNativeMetadata() throws Exception {
        Fixtures.install(store, Fixtures.asset("dictionary-test.zip"), 24);
        examples();
        assertEquals("트로이카", candidates("тройка", false, false, true).get(0).word());
        Candidate nativeVerb = candidates("deutda", true, false, false).get(0);
        assertEquals("고유어", store.detail(nativeVerb.entryId(), store.state().revision()).nativeStatus());
        assertTrue(candidates("gachi", true, false, false).stream().anyMatch(c -> c.word().equals("같이")));
        assertTrue(candidates("fazhan", true, false, false).isEmpty());
        assertTrue(candidates("computer", false, true, false).isEmpty());
    }

    @Test public void sqliteMadeByUpstreamAndReplacementAreAtomic() throws Exception {
        File database = Fixtures.asset("dictionary-test.db");
        try (android.database.sqlite.SQLiteDatabase fixture = android.database.sqlite.SQLiteDatabase
                .openDatabase(database.getPath(), null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)) {
            fixture.execSQL("UPDATE entries SET raw_json=? WHERE written_form=?",
                    new Object[]{"{\"feat\":[{\"att\":\"originLanguage\",\"val\":\"eng\"}]}", "컴퓨터"});
        }
        long first = Fixtures.install(store, database, 24).revision();
        examples();
        File broken = new File(Fixtures.APP.getCacheDir(), "invalid.zip");
        try (FileOutputStream out = new FileOutputStream(broken)) {
            out.write("dictionary-invalid".getBytes(StandardCharsets.UTF_8));
        }
        assertTrue(store.importFile(Uri.fromFile(broken), "invalid.zip"));
        Fixtures.await("invalid import result", 8_000, () -> !store.state().error().isEmpty());
        assertEquals(first, store.state().revision());
        assertEquals("經濟", candidates("jingji", false, true, false).get(0).origin());
        assertTrue(store.rebuild());
        Fixtures.await("rebuild", 25_000, () -> store.state().revision() > first && store.state().phase().isEmpty());
        assertEquals(24, store.state().count());
        long rebuilt = store.state().revision();
        assertTrue(store.remove());
        Fixtures.await("delete", 10_000, () -> store.state().revision() > rebuilt);
        assertEquals(0, store.state().count());
        assertTrue(candidates("jingji", false, true, false).isEmpty());
    }

    @Test public void phraseComponentsKeepTheirSourceAndDoNotOverrideStandaloneEntries() throws Exception {
        String[][] rows = {{"일산화-탄소", "一酸化炭素"}, {"인터넷·방송", "internet放送"},
                {"아이스^크림", "icecream"}, {"탄소", "炭素"}};
        Fixtures.install(store, makeDictionary("phrase-components.zip", rows), rows.length);
        Candidate component = candidates("일산화", true, false, false).get(0);
        assertEquals("一酸化", component.origin());
        assertTrue(component.definition().contains("일산화-탄소"));
        assertTrue(component.definition().contains("完整词条释义"));
        assertEquals("internet", candidates("인터넷", true, false, false).get(0).origin());
        assertEquals("放送", candidates("방송", true, false, false).get(0).origin());
        assertTrue(candidates("아이스", true, false, false).isEmpty());
        List<Candidate> standalone = candidates("탄소", true, false, false);
        assertEquals(1, standalone.size());
        assertEquals("炭素", standalone.get(0).origin());
    }

    @Test public void globalRankingUsesLengthPositionAndAdjacentSpellings() throws Exception {
        String[][] rows = {{"담궐두통", "痰厥頭痛"}, {"두통치료", "頭痛治療"}, {"담두통고", "痰頭痛膏"},
                {"편두통", "偏頭痛"}, {"두통약", "頭痛藥"}, {"두통고", "頭痛膏"},
                {"두통", "頭痛", "第一条释义"}, {"두통", "頭痛", "第二条释义"},
                {"가람가람", "toutong"}, {"가나", "touch"}, {"두통식", "頭痛式"}, {"로마", "toutong"},
                {"·국·", "國"}, {"가스관", "gas管"}, {"한", "韓"}, {"한국", "韓國"}};
        long version = Fixtures.install(store, makeDictionary("global-ranking.zip", rows), rows.length).revision();
        List<DictionaryStore.Hit> hits = store.find("toutong", Romanizer.Scheme.RR2000, true, true, true, false, version);
        assertEquals(Arrays.asList("toutong", "頭痛", "頭痛式", "頭痛膏", "頭痛藥", "偏頭痛",
                        "toutong", "頭痛治療", "痰頭痛膏", "痰厥頭痛"),
                hits.stream().map(hit -> hit.candidate().origin()).collect(Collectors.toList()));
        assertTrue(hits.get(0).exact());
        assertTrue(hits.get(1).exact());
        assertFalse(hits.get(2).exact());
        assertEquals(Arrays.asList("第一条释义", "第二条释义"), store.details(hits.get(1).candidate(), version)
                .stream().flatMap(detail -> detail.senses().stream()).map(DictionaryStore.Sense::definition)
                .collect(Collectors.toList()));
        assertEquals("국", candidates("國", false, true, false).get(0).word());
        List<DictionaryStore.Hit> mixed = store.find("gas", Romanizer.Scheme.RR2000, false, false, true, false, version);
        assertEquals("gas管", mixed.get(0).candidate().origin());
        assertFalse(mixed.get(0).exact());
        List<DictionaryStore.Hit> han = store.find("han", Romanizer.Scheme.RR2000, true, true, false, false, version);
        assertEquals("韓", han.get(0).candidate().origin());
        assertEquals(1L, han.stream().filter(hit -> hit.candidate().origin().equals("韓")).count());
        assertEquals("한국", candidates("hangug", true, false, false).get(0).word());
    }

    @Test public void earlierSqlOrderCannotHideShorterMatches() throws Exception {
        String[][] rows = new String[41][];
        for (int i = 0; i < rows.length - 1; i++)
            rows[i] = new String[]{"가가가" + (char) ('가' + i), "tokaaaa" + i};
        rows[40] = new String[]{"토큰", "tokzz"};
        long version = Fixtures.install(store, makeDictionary("rank-limit.zip", rows), rows.length).revision();
        List<DictionaryStore.Hit> hits = store.find("tok", Romanizer.Scheme.RR2000, false, false, true, false, version);
        assertEquals(32, hits.size());
        assertEquals("토큰", hits.get(0).candidate().word());
    }

    @Test public void fuzzyLookupRanksAndLabelsOnlyActualMatchingChannels() throws Exception {
        String[][] rows = {{"중국","中國"}, {"경제","經濟"}, {"정치","政治"}, {"신문","新聞"},
                {"두통","頭痛"}, {"한","韓"}, {"시간","時間"}, {"컴퓨터","computer"},
                {"폰","phone"}, {"포토","photo"}, {"시스템","system"}, {"테크놀로지","technology"},
                {"레스토랑","restaurant"}, {"카페","café"}, {"센터","center"}, {"컬러","colour"},
                {"가한한나","가韓han나"}};
        long version = Fixtures.install(store, makeDictionary("fuzzy-lookup.zip", rows), rows.length).revision();
        for (String[] example : new String[][]{{"zongguo","中國"}, {"jinji","經濟"}, {"zenzhi","政治"},
                {"sinwen","新聞"}, {"zonggu","中國"}})
            checkFuzzy(example, DictionaryStore.PINYIN_BADGE, true, false, false, version);
        for (String[] example : new String[][]{{"computr","computer"}, {"computter","computer"},
                {"computor","computer"}, {"compuetr","computer"}, {"compt","computer"}, {"fon","phone"},
                {"foto","photo"}, {"sistem","system"}, {"teknology","technology"}, {"restoran","restaurant"},
                {"kafe","café"}, {"senter","center"}, {"kompyuter","computer"}})
            checkFuzzy(example, DictionaryStore.LOAN_BADGE, false, true, false, version);
        checkFuzzy(new String[]{"shigan","時間"}, 0, false, false, true, version);
        assertEquals(DictionaryStore.PINYIN_BADGE, candidatesWithSources("toutong", version).get(0).badges());
        assertEquals(0, candidatesWithSources("dutong", version).get(0).badges());
        assertEquals(DictionaryStore.LOAN_BADGE, candidatesWithSources("computer", version).get(0).badges());
        assertEquals(0, candidatesWithSources("keompyuteo", version).get(0).badges());
        assertEquals(0, candidatesWithSources("han", version).get(0).badges());
        assertTrue(store.find("han", Romanizer.Scheme.RR2000, false, true, true, false,
                version, FuzzyConfig.DEFAULT, null).stream().anyMatch(hit ->
                hit.candidate().word().equals("가한한나") && hit.badges() == 3));
        assertEquals("colour", candidatesWithSources("color", version).get(0).candidate().origin());
        assertTrue(candidatesWithSources("color", version).get(0).exact());
        assertEquals(DictionaryStore.LOAN_BADGE, candidatesWithSources("cafe", version).get(0).badges());
        assertEquals(candidatesWithSources("computer", version), store.find("computer", Romanizer.Scheme.RR2000,
                true, true, true, false, version, FuzzyConfig.OFF, null));
        assertTrue(store.findFuzzy("zongguo", Romanizer.Scheme.RR2000, true, true, true,
                version, FuzzyConfig.OFF, java.util.Collections.emptyList(), null).isEmpty());
        assertTrue(store.findFuzzy("computer", Romanizer.Scheme.RR2000, false, false, true,
                version, FuzzyConfig.DEFAULT, candidatesWithSources("computer", version), null).stream()
                .filter(hit -> hit.candidate().origin().equals("computer")).count() == 1);
        android.os.CancellationSignal cancelled = new android.os.CancellationSignal();
        cancelled.cancel();
        try {
            store.findFuzzy("computr", Romanizer.Scheme.RR2000, true, true, true, version,
                    FuzzyConfig.DEFAULT, java.util.Collections.emptyList(), cancelled);
            org.junit.Assert.fail("Expected cancellation");
        } catch (android.os.OperationCanceledException expected) {
            // Cancelled requests cannot return stale cursor results.
        }
    }

    @Test public void fuzzyParentSwitchPreservesTheIndependentRuleSelection() {
        Prefs prefs = new Prefs(Fixtures.APP);
        String rule = FuzzyConfig.Rule.Z_ZH.key(), parent = FuzzyConfig.PINYIN;
        boolean beforeRule = prefs.flag(rule, true), beforeParent = prefs.flag(parent, true);
        try {
            prefs.set(rule, false);
            prefs.set(parent, false);
            assertFalse(prefs.fuzzyConfig().enabled(FuzzyConfig.Rule.Z_ZH));
            assertFalse(prefs.fuzzyConfig().enabled(FuzzyConfig.Rule.C_CH));
            prefs.set(parent, true);
            assertFalse(new Prefs(Fixtures.APP).fuzzyConfig().enabled(FuzzyConfig.Rule.Z_ZH));
            assertTrue(new Prefs(Fixtures.APP).fuzzyConfig().enabled(FuzzyConfig.Rule.C_CH));
        } finally {
            prefs.set(rule, beforeRule);
            prefs.set(parent, beforeParent);
        }
    }

    private List<DictionaryStore.Hit> candidatesWithSources(String raw, long version) {
        return store.find(raw, Romanizer.Scheme.RR2000, true, true, true, false, version, FuzzyConfig.DEFAULT, null);
    }

    private void checkFuzzy(String[] example, int badge, boolean pinyin, boolean loan, boolean roman, long version) {
        List<DictionaryStore.Hit> normal = store.find(example[0], Romanizer.Scheme.RR2000, roman, pinyin,
                loan, false, version, FuzzyConfig.DEFAULT, null);
        assertTrue(example[0], store.findFuzzy(example[0], Romanizer.Scheme.RR2000, roman, pinyin, loan,
                version, FuzzyConfig.DEFAULT, normal, null).stream().anyMatch(hit ->
                hit.candidate().origin().equals(example[1]) && hit.badges() == badge
                        && hit.channels().stream().anyMatch(channel -> channel.tier() > 0)));
    }

    private File makeDictionary(String name, String[][] rows) throws Exception {
        org.json.JSONArray entries = new org.json.JSONArray();
        for (int i = 0; i < rows.length; i++) {
            org.json.JSONObject entry = new org.json.JSONObject();
            entry.put("val", Integer.toString(i + 1));
            entry.put("Lemma", new org.json.JSONObject().put("feat", new org.json.JSONObject()
                    .put("att", "writtenForm").put("val", rows[i][0])));
            entry.put("feat", new org.json.JSONArray().put(new org.json.JSONObject()
                    .put("att", "origin").put("val", rows[i][1])));
            entry.put("Sense", new org.json.JSONObject().put("val", "1").put("feat", new org.json.JSONObject()
                    .put("att", "definition").put("val", rows[i].length > 2 ? rows[i][2] : "完整词条释义")));
            entries.put(entry);
        }
        org.json.JSONObject document = new org.json.JSONObject().put("LexicalResource", new org.json.JSONObject()
                .put("Lexicon", new org.json.JSONObject().put("LexicalEntry", entries)));
        File file = new File(Fixtures.APP.getCacheDir(), name);
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new FileOutputStream(file))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("dictionary.json"));
            zip.write(document.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return file;
    }

    @Test public void fullPublishedInputs() {
        Bundle args = InstrumentationRegistry.getArguments();
        String name = args.getString("fullFile");
        Assume.assumeTrue(name != null);
        File original = new File(Fixtures.APP.getFilesDir(), name);
        String expected = args.getString("entries");
        if (Boolean.parseBoolean(args.getString("indexOnly", "false"))) {
            Fixtures.await("load the existing index", 15_000, () -> store.state().phase().isEmpty());
            assertEquals(name, store.state().name());
            if (expected != null) assertEquals(Integer.parseInt(expected), store.state().count());
        } else {
            assertTrue(original.isFile());
            long before = SystemClock.elapsedRealtime();
            DictionaryStore.State loaded = Fixtures.install(store, original,
                    expected == null ? 0 : Integer.parseInt(expected));
            Log.i("RomanDemoTest", original.getName() + ": entries=" + loaded.count()
                    + ", importMs=" + (SystemClock.elapsedRealtime() - before));
        }
        long searchTime = SystemClock.elapsedRealtime();
        assertTrue(candidates("jingji", false, true, false).stream()
                .anyMatch(c -> c.word().equals("경제") && c.origin().equals("經濟")));
        assertEquals("컴퓨터", candidates("computer", false, false, true).get(0).word());
        assertTrue(candidates("sudo", true, false, false).stream().map(Candidate::origin)
                .collect(Collectors.toSet()).containsAll(java.util.Arrays.asList("首都", "水道", "修道")));
        assertEquals("個人taxi", candidates("gaeintaeksi", true, false, false).stream()
                .filter(c -> c.word().equals("개인택시")).findFirst().get().origin());
        assertEquals("gas管", candidates("gaseugwan", true, false, false).stream()
                .filter(c -> c.word().equals("가스관")).findFirst().get().origin());
        Log.i("RomanDemoTest", original.getName() + ": fiveQueriesMs=" + (SystemClock.elapsedRealtime() - searchTime));
    }

    @Test public void millionEntryFixture() {
        String file = InstrumentationRegistry.getArguments().getString("stressFile");
        Assume.assumeTrue(file != null);
        long start = SystemClock.elapsedRealtime();
        DictionaryStore.State installed = Fixtures.install(store, new File(Fixtures.APP.getFilesDir(), file), 1_000_000);
        long elapsed = SystemClock.elapsedRealtime() - start;
        long query = SystemClock.elapsedRealtime();
        List<DictionaryStore.Hit> matches = store.find("가가가", Romanizer.Scheme.MOE1959, true,
                false, false, true, installed.revision());
        assertTrue(matches.stream().anyMatch(hit -> hit.candidate().word().equals("가가가") && hit.exact()));
        Log.i("RomanDemoTest", file + ": entries=" + installed.count() + ", importMs=" + elapsed
                + ", queryMs=" + (SystemClock.elapsedRealtime() - query));
    }

    private void examples() {
        assertEquals("경제", candidates("jīngjì", false, true, false).get(0).word());
        assertEquals("經濟", candidates("经济", false, true, false).get(0).origin());
        assertEquals("經濟", candidates("經濟", false, true, false).get(0).origin());
        assertEquals("발전", candidates("fazhan", false, true, false).get(0).word());
        assertEquals("서비스", candidates("service", false, false, true).get(0).word());
        Candidate computer = candidates("computer", false, false, true).get(0);
        assertEquals("컴퓨터", computer.word());
        assertEquals("computer", computer.origin());
        assertEquals("eng", store.detail(computer.entryId(), store.state().revision()).language());
        List<Candidate> homonyms = candidates("sudo", true, false, false);
        Set<String> origins = homonyms.stream().map(Candidate::origin).collect(Collectors.toSet());
        assertEquals(3, homonyms.size());
        assertTrue(origins.contains("首都"));
        assertTrue(origins.contains("水道"));
        assertTrue(origins.contains("修道"));
        assertEquals("中國", candidates("zhongguo", false, true, false).get(0).origin());
        assertTrue(candidates("chongyao", false, true, false).stream().anyMatch(c -> c.origin().equals("重要")));
        assertTrue(candidates("yinhang", false, true, false).stream().anyMatch(c -> c.origin().equals("銀行")));
        assertTrue(candidates("yinxing", false, true, false).stream().anyMatch(c -> c.origin().equals("銀杏")));
        assertEquals("個人taxi", candidates("gerentaxi", false, true, false).get(0).origin());
        assertEquals("gas管", store.find("gas", Romanizer.Scheme.RR2000, false, false, true,
                false, store.state().revision()).get(0).candidate().origin());
        Candidate verb = candidates("gongbuhada", true, false, false).get(0);
        assertEquals("工夫하다", verb.origin());
        DictionaryStore.Detail detail = store.detail(verb.entryId(), store.state().revision());
        assertNotNull(detail);
        assertTrue(detail.forms().contains("공부합니다"));
        assertFalse(detail.senses().get(0).definition().isEmpty());
        assertTrue(store.find("jingj", Romanizer.Scheme.RR2000, false, true, false,
                false, store.state().revision()).stream().anyMatch(h -> h.candidate().word().equals("경제") && !h.exact()));
    }

    private List<Candidate> candidates(String text, boolean ko, boolean pinyin, boolean loan) {
        return store.find(text, Romanizer.Scheme.RR2000, ko, pinyin, loan,
                true, store.state().revision()).stream().map(DictionaryStore.Hit::candidate).collect(Collectors.toList());
    }
}
