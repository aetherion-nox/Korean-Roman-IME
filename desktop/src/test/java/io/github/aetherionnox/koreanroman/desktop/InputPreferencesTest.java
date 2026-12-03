package io.github.aetherionnox.koreanroman.desktop;

import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import java.nio.file.Files;
import java.util.prefs.Preferences;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class InputPreferencesTest {
    @Rule public TemporaryFolder directory = new TemporaryFolder();

    @Test public void separatorsUseApostropheByDefaultAndPersistMultipleSymbols() throws Exception {
        var home = directory.getRoot().toPath();
        assertEquals("'", SeparationKeys.load(home).characters());
        assertEquals("g'a", SeparationKeys.load(home).normalize("g'a"));
        SeparationKeys.parse("/;·/").save(home);
        var keys = SeparationKeys.load(home);
        assertEquals("/;·", keys.characters());
        assertEquals("g'a'n'a", keys.normalize("g/a;n·a"));
        for (var scheme : Romanizer.Scheme.values()) {
            assertEquals(Romanizer.compose("g'a", scheme), Romanizer.compose(keys.normalize("g/a"), scheme));
            assertEquals(Romanizer.standalone("g'a", scheme), Romanizer.standalone(keys.normalize("g/a"), scheme));
        }
        assertEquals("g-a", keys.normalize("g-a"));
    }

    @Test public void rejectsWorkingKeysAndHandlesMalformedAndEmptyFiles() throws Exception {
        for (String input : new String[]{"abc", "3", "😀", "\u0001"}) {
            assertThrows(IllegalArgumentException.class, () -> SeparationKeys.parse(input));
        }
        var home = directory.getRoot().toPath();
        SeparationKeys.parse("").save(home);
        assertEquals("", SeparationKeys.load(home).characters());
        Files.writeString(home.resolve(SeparationKeys.FILE), "v1 unsafe-symbol\n");
        assertEquals("'", SeparationKeys.load(home).characters());
    }

    @Test public void candidatePagingKeysDefaultToMinusPlusAndSurviveReload() throws Exception {
        var home = directory.getRoot().toPath();
        var defaults = CandidatePagingKeys.load(home);
        assertEquals("-", CandidatePagingKeys.label(defaults.previous()));
        assertEquals("+", CandidatePagingKeys.label(defaults.next()));
        var custom = CandidatePagingKeys.parse("Page Up", "]");
        custom.save(home);
        assertEquals(custom, CandidatePagingKeys.load(home));
        assertEquals("PageUp", CandidatePagingKeys.label(custom.previous()));
        assertEquals("]", CandidatePagingKeys.label(custom.next()));
        assertThrows(IllegalArgumentException.class, () -> CandidatePagingKeys.parse("-", "-"));
        assertThrows(IllegalArgumentException.class, () -> CandidatePagingKeys.parse("A", "PageDown"));
        Files.writeString(home.resolve(CandidatePagingKeys.FILE), "v1 0 0");
        assertEquals(defaults, CandidatePagingKeys.load(home));
        Files.writeString(home.resolve(CandidatePagingKeys.FILE), "v1 45 43");
        assertEquals(defaults, CandidatePagingKeys.load(home));
    }

    @Test public void existingMasterAndFineOptionsControlSearchSnapshot() throws Exception {
        var p = Preferences.userRoot().node("korean-ime-test/" + java.util.UUID.randomUUID());
        try {
            var a = FuzzyPreferences.read(p);
            assertTrue(a.enabled(FuzzyConfig.Rule.Z_ZH));
            assertEquals(FuzzyConfig.Strength.BALANCED, a.strength);
            p.putBoolean(FuzzyConfig.Rule.Z_ZH.key(), false);
            p.putBoolean(FuzzyConfig.SOUND, false);
            p.put(FuzzyPreferences.STRENGTH, "LOOSE");
            var b = FuzzyPreferences.read(p);
            assertFalse(b.enabled(FuzzyConfig.Rule.Z_ZH));
            assertTrue(b.enabled(FuzzyConfig.Rule.C_CH));
            assertFalse(b.enabled(FuzzyConfig.Rule.PH_F));
            assertTrue(b.enabled(FuzzyConfig.Rule.MISSING));
            assertEquals(FuzzyConfig.Strength.LOOSE, b.strength);
            assertNotEquals(a, b);
            assertEquals(b, FuzzyPreferences.read(p));
            p.putBoolean(FuzzyConfig.MASTER, false);
            assertFalse(FuzzyPreferences.read(p).enabled(FuzzyConfig.Rule.C_CH));
        } finally {
            p.removeNode();
        }
    }
}
