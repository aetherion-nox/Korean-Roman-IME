package io.github.aetherionnox.koreanroman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Collections;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public class BuiltinDictionaryOnDeviceTest {
    private final DictionaryStore store = DictionaryStore.get(Fixtures.APP);

    @Test public void fullApkInstallsDictionaryAndSupportsJapaneseLookupAndReplacement() throws Exception {
        assertTrue(store.hasBuiltin());
        Fixtures.await("built-in dictionary ready", 360_000,
                () -> store.state().phase().isEmpty()
                        && (store.state().count() > 0 || !store.state().error().isEmpty()));
        int entries = Integer.parseInt(androidx.test.platform.app.InstrumentationRegistry.getArguments()
                .getString("builtinEntryCount", "56555"));
        assertEquals(store.state().error(), entries, store.state().count());
        long revision = store.state().revision();
        assertJapanese("발전", store.find("hatten", Romanizer.Scheme.RR2000,
                false, false, false, true, true, revision, FuzzyConfig.DEFAULT, null));
        assertTrue(store.find("hatten", Romanizer.Scheme.RR2000,
                false, false, false, false, true, revision, FuzzyConfig.DEFAULT, null).isEmpty());
        assertJapanese("결혼", fuzzy("kekon", revision, FuzzyConfig.DEFAULT));
        assertJapanese("동경", store.find("toukyou", Romanizer.Scheme.RR2000,
                false, false, false, true, true, revision, FuzzyConfig.DEFAULT, null));
        assertJapanese("동경", fuzzy("tokyo", revision, FuzzyConfig.DEFAULT));
        FuzzyConfig withoutGemination = FuzzyConfig.snapshot(
                key -> !key.equals(FuzzyConfig.Rule.JP_GEMINATE.key()), FuzzyConfig.Strength.BALANCED);
        assertFalse(fuzzy("kekon", revision, withoutGemination).stream()
                .anyMatch(hit -> hit.candidate().word().equals("결혼")));
        assertTrue(store.find("jingji", Romanizer.Scheme.RR2000, false, true, false, true, revision)
                .stream().anyMatch(hit -> hit.candidate().word().equals("경제")));
        assertTrue(store.find("computer", Romanizer.Scheme.RR2000, false, false, true, true, revision)
                .stream().anyMatch(hit -> hit.candidate().word().equals("컴퓨터")));

        Prefs prefs = new Prefs(Fixtures.APP);
        UiLanguage original = prefs.uiLanguage();
        try {
            String[] expected = {"词典", "詞典", "Dictionary", "辞書", "사전"};
            for (UiLanguage language : UiLanguage.values()) {
                prefs.set(UiLanguage.KEY, language);
                assertEquals(expected[language.ordinal()], UiLanguage.text(Fixtures.APP, "词典"));
                assertTrue(UiLanguage.LANGUAGE_NAMES.contains(language.label));
            }
        } finally {
            prefs.set(UiLanguage.KEY, original);
        }
        Fixtures.install(store, Fixtures.asset("dictionary-test.zip"), 24);
        assertTrue(store.hasBuiltin());
        assertEquals(24, store.state().count());
    }

    private List<DictionaryStore.Hit> fuzzy(String input, long revision, FuzzyConfig config) {
        return store.findFuzzy(input, Romanizer.Scheme.RR2000, false, false, false,
                true, revision, config, Collections.emptyList(), null);
    }

    private static void assertJapanese(String word, List<DictionaryStore.Hit> hits) {
        assertTrue(word + " via Japanese", hits.stream().anyMatch(hit -> hit.candidate().word().equals(word)
                && (hit.badges() & DictionaryStore.JAPANESE_BADGE) != 0));
    }
}
