package io.github.aetherionnox.koreanroman;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AndroidReleases {
    static final String REPOSITORY = "aetherion-nox/Korean-Roman-IME";
    private static final Pattern VERSION = Pattern.compile(
            "v?(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)"
            + "(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?");

    record Release(String tag, boolean preview, boolean draft, List<String> assets) {
        String page() { return "https://github.com/" + REPOSITORY + "/releases/tag/" + tag.replace("+", "%2B"); }
    }
    record Latest(Release stable, Release preview) {}

    static Latest latest(List<Release> releases) {
        Release stable = null;
        Release preview = null;
        for (Release release : releases) {
            if (release.draft() || !release.tag().startsWith("v")) continue;
            Matcher version = VERSION.matcher(release.tag());
            if (!version.matches() || release.preview() != (version.group(4) != null)) continue;
            String prefix = "Korean-Roman-IME-" + release.tag();
            if (!release.assets().contains(prefix + "-with-dictionary.apk")
                    && !release.assets().contains(prefix + "-without-dictionary.apk")) continue;
            if (release.preview()) {
                if (preview == null || isNewer(release, preview.tag())) preview = release;
            } else {
                if (stable == null || isNewer(release, stable.tag())) stable = release;
            }
        }
        return new Latest(stable, preview);
    }

    static boolean isNewer(Release candidate, String current) {
        if (candidate == null || current == null) return false;
        Matcher left = VERSION.matcher(candidate.tag());
        Matcher right = VERSION.matcher(current);
        if (!left.matches() || !right.matches()) return false;
        for (int component = 1; component <= 3; component++) {
            int compared = number(left.group(component), right.group(component));
            if (compared != 0) return compared > 0;
        }
        String preLeft = left.group(4);
        String preRight = right.group(4);
        if (preLeft == null || preRight == null) return preLeft == null && preRight != null;
        String[] a = preLeft.split("\\.");
        String[] b = preRight.split("\\.");
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            boolean an = a[i].matches("[0-9]+");
            boolean bn = b[i].matches("[0-9]+");
            int compared = an && bn ? number(a[i], b[i]) : an != bn ? (an ? -1 : 1) : a[i].compareTo(b[i]);
            if (compared != 0) return compared > 0;
        }
        return a.length > b.length;
    }

    private static int number(String a, String b) {
        int length = Integer.compare(a.length(), b.length());
        return length != 0 ? length : a.compareTo(b);
    }
}
