package io.github.aetherionnox.koreanroman.desktop;

import org.junit.Test;

import static org.junit.Assert.*;

public class WindowsUpdateTest {
    private static String entry(String tag, boolean draft, boolean pre, boolean installer) {
        var version = tag.replaceFirst("^(windows-)?v", "");
        return "{\"tag_name\":\"" + tag + "\",\"draft\":" + draft + ",\"prerelease\":" + pre
                + ",\"assets\":" + (installer ? "[{\"name\":\"Korean-Roman-IME-Windows-v" + version
                + "-x64-Setup.exe\",\"state\":\"uploaded\",\"size\":4096}]" : "[]") + "}";
    }

    private static String releases(String... entries) { return "[" + String.join(",", entries) + "]"; }

    @Test public void betaOnlyOffersPublishedWindowsPackagesAndSortsNumbers() {
        var result = WindowsUpdate.newer("2.0.0-beta.2", releases(
                entry("windows-v2.0.0-beta.3", false, true, true),
                entry("v3.0.0", false, false, true), // Android tag must never qualify.
                entry("windows-v2.0.0-beta.10", false, true, true),
                entry("windows-v3.0.0-beta.1", true, true, true),
                entry("windows-v3.0.0-beta.2", false, true, false)));
        var release = result.orElseThrow();
        assertEquals("2.0.0-beta.10", release.version());
        assertEquals("https://github.com/aetherion-nox/Korean-Roman-IME/releases/tag/windows-v2.0.0-beta.10",
                release.page().toString());
    }

    @Test public void finalWinsOverItsBetasButStableNeverOffersPreview() {
        var json = releases(entry("windows-v2.0.0-beta.11", false, true, true),
                entry("windows-v2.0.0", false, false, true),
                entry("windows-v3.0.0-beta.1", false, true, true));
        assertEquals("3.0.0-beta.1", WindowsUpdate.newer("2.0.0-beta.1", json).orElseThrow().version());
        assertEquals("2.0.0", WindowsUpdate.newer("1.2.0", json).orElseThrow().version());
        assertTrue(WindowsUpdate.newer("2.0.0", json).isEmpty());
        assertEquals("2.0.0", WindowsUpdate.newer("2.0.0-beta.1",
                releases(entry("windows-v2.0.0-beta.11", false, true, true),
                         entry("windows-v2.0.0", false, false, true))).orElseThrow().version());
    }

    @Test public void onlyBetaBuildsEnablePreviewButton() {
        assertTrue(WindowsUpdate.preview("2.0.0-beta.1"));
        assertFalse(WindowsUpdate.preview("2.0.0"));
        assertFalse(WindowsUpdate.preview("development"));
    }

    @Test public void ignoresCurrentAndOldOrMalformedReleases() {
        assertTrue(WindowsUpdate.newer("2.0.0-beta.1", releases(entry("windows-v2.0.0-beta.1", false, true, true),
                entry("windows-v1.2.0", false, false, true),
                entry("windows-v../../login", false, false, true),
                entry("windows-v3.0.0-beta.broken", false, true, true))).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> WindowsUpdate.newer("development", "[]"));
        assertThrows(RuntimeException.class, () -> WindowsUpdate.newer("2.0.0-beta.1", "{\"message\":\"rate limit\"}"));
    }
}
