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
        var release = result.prerelease().orElseThrow();
        assertTrue(result.stable().isEmpty());
        assertEquals("2.0.0-beta.10", release.version());
        assertEquals("https://github.com/aetherion-nox/Korean-Roman-IME/releases/tag/windows-v2.0.0-beta.10",
                release.page().toString());
    }

    @Test public void bothChannelsAreShownFromAStableBuild() {
        var json = releases(entry("windows-v2.1.0-beta.11", false, true, true),
                entry("windows-v2.0.0", false, false, true),
                entry("windows-v3.0.0-rc.1", false, true, true));
        var current = WindowsUpdate.newer("1.2.0", json);
        assertEquals("2.0.0", current.stable().orElseThrow().version());
        assertEquals("3.0.0-rc.1", current.prerelease().orElseThrow().version());
        assertTrue(WindowsUpdate.newer("2.0.0", json).stable().isEmpty());
        assertTrue(WindowsUpdate.newer("3.0.0", json).prerelease().isEmpty());
    }

    @Test public void previewBuildCanUpgradeToFinalAndShowsLaterPreviewSeparately() {
        var current = WindowsUpdate.newer("2.0.0-beta.1", releases(
                entry("windows-v2.0.0-beta.11", false, true, true),
                entry("windows-v2.0.0", false, false, true),
                entry("windows-v2.0.0-beta.03", false, true, true)));
        assertEquals("2.0.0", current.stable().orElseThrow().version());
        assertEquals("2.0.0-beta.11", current.prerelease().orElseThrow().version());
    }

    @Test public void repositoryPreviewSuffixIsAccepted() {
        var result = WindowsUpdate.newer("1.0.2-preview.1", releases(
                entry("windows-v1.0.2-preview.2", false, true, true),
                entry("windows-v1.0.2", false, false, true)));
        assertEquals("1.0.2", result.stable().orElseThrow().version());
        assertEquals("1.0.2-preview.2", result.prerelease().orElseThrow().version());
    }

    @Test public void ignoresCurrentAndOldOrMalformedReleases() {
        var result = WindowsUpdate.newer("2.0.0-beta.1", releases(entry("windows-v2.0.0-beta.1", false, true, true),
                entry("windows-v1.2.0", false, false, true),
                entry("windows-v../../login", false, false, true),
                entry("windows-v3.0.0-beta..7", false, true, true)));
        assertTrue(result.stable().isEmpty());
        assertTrue(result.prerelease().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> WindowsUpdate.newer("development", "[]"));
        assertThrows(RuntimeException.class, () -> WindowsUpdate.newer("2.0.0-beta.1", "{\"message\":\"rate limit\"}"));
    }
}
