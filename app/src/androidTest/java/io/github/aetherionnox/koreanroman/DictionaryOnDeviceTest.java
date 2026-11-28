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
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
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
        long first = Fixtures.install(store, Fixtures.asset("dictionary-test.db"), 24).revision();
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
        Fixtures.await("rebuild", 25_000, () -> store.state().revision() > first);
        assertEquals(24, store.state().count());
        long rebuilt = store.state().revision();
        assertTrue(store.remove());
        Fixtures.await("delete", 10_000, () -> store.state().revision() > rebuilt);
        assertEquals(0, store.state().count());
        assertTrue(candidates("jingji", false, true, false).isEmpty());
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
        assertEquals("gas管", candidates("gas", false, false, true).get(0).origin());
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
