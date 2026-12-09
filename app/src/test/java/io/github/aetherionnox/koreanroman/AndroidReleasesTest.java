package io.github.aetherionnox.koreanroman;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public final class AndroidReleasesTest {
    private static AndroidReleases.Release release(String tag, boolean preview) {
        return release(tag, preview, false, "Korean-Roman-IME-" + tag + "-with-dictionary.apk");
    }

    private static AndroidReleases.Release release(String tag, boolean preview, boolean draft, String asset) {
        return new AndroidReleases.Release(tag, preview, draft, List.of(asset));
    }

    @Test public void selectsStableAndPreviewIndependentlyBySemanticVersion() {
        var result = AndroidReleases.latest(List.of(
                release("v2.0.0-beta.2", true),
                release("v2.0.0-beta.10", true),
                release("v1.2.9", false),
                release("v1.2.10", false)));
        assertEquals("v1.2.10", result.stable().tag());
        assertEquals("v2.0.0-beta.10", result.preview().tag());
        assertFalse(AndroidReleases.isNewer(result.stable(), "2.0.0-beta.2"));
        assertTrue(AndroidReleases.isNewer(result.preview(), "2.0.0-beta.2"));
        assertTrue(AndroidReleases.isNewer(result.preview(), "1.2.2"));
    }

    @Test public void excludesResourcesWindowsDraftsAndAndroidTagsWithoutMatchingApk() {
        var result = AndroidReleases.latest(List.of(
                release("windows-v9.0.0", false),
                release("v8.0.0", false, true, "Korean-Roman-IME-v8.0.0-with-dictionary.apk"),
                release("v7.0.0", false, false, "README.zip"),
                release("v6.0.0-beta.1", false),
                release("v5.0.0", true),
                release("v4.0.0", false, false, "Korean-Roman-IME-v1.2.2-with-dictionary.apk"),
                release("v1.2.2", false, false, "Korean-Roman-IME-v1.2.2-without-dictionary.apk")));
        assertEquals("v1.2.2", result.stable().tag());
        assertNull(result.preview());
        assertFalse(AndroidReleases.isNewer(result.stable(), "1.2.2"));
    }

    @Test public void finalReleaseIsNewerThanSameVersionPrerelease() {
        var stable = release("v2.0.0", false);
        assertTrue(AndroidReleases.isNewer(stable, "2.0.0-rc.2"));
        assertFalse(AndroidReleases.isNewer(stable, "2.0.1-beta.1"));
        assertFalse(AndroidReleases.isNewer(stable, "unrecognized"));
        assertFalse(AndroidReleases.isNewer(null, "1.2.2"));
    }
}
