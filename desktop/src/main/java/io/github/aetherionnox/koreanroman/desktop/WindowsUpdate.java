package io.github.aetherionnox.koreanroman.desktop;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Pattern;

final class WindowsUpdate {
    private static final String REPO = "aetherion-nox/Korean-Roman-IME";
    private static final String TAG = "windows-v";
    private static final URI RELEASES = URI.create("https://api.github.com/repos/" + REPO + "/releases?per_page=50");
    private static final Pattern VERSION = Pattern.compile(
            "(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?");
    private static final Pattern NUMERIC_IDENTIFIER = Pattern.compile("[0-9]+");
    private static final int LIMIT = 2 * 1024 * 1024;

    private WindowsUpdate() {}

    record Release(String version, URI page) {}

    record Result(Optional<Release> stable, Optional<Release> prerelease) {}

    private record Version(int major, int minor, int patch, String prerelease) implements Comparable<Version> {
        static Version parse(String text) {
            if (text.length() > 120) return null;
            var match = VERSION.matcher(text);
            if (!match.matches()) return null;
            var preview = match.group(4);
            if (preview != null) {
                for (String id : identifiers(preview))
                    if (numeric(id) && id.length() > 1 && id.startsWith("0")) return null;
            }
            return new Version(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)),
                    Integer.parseInt(match.group(3)), preview);
        }

        boolean preview() { return prerelease != null; }

        private static String[] identifiers(String preview) { return preview.split("[.]"); }

        private static boolean numeric(String value) { return NUMERIC_IDENTIFIER.matcher(value).matches(); }

        @Override public int compareTo(Version other) {
            if (major != other.major) return Integer.compare(major, other.major);
            if (minor != other.minor) return Integer.compare(minor, other.minor);
            if (patch != other.patch) return Integer.compare(patch, other.patch);
            if (!preview() || !other.preview()) return Boolean.compare(other.preview(), preview());
            var left = identifiers(prerelease);
            var right = identifiers(other.prerelease);
            for (int i = 0; i < Math.min(left.length, right.length); i++) {
                boolean leftNumber = numeric(left[i]), rightNumber = numeric(right[i]);
                if (leftNumber != rightNumber) return leftNumber ? -1 : 1;
                if (leftNumber && left[i].length() != right[i].length())
                    return Integer.compare(left[i].length(), right[i].length());
                int compare = left[i].compareTo(right[i]);
                if (compare != 0) return compare;
            }
            return Integer.compare(left.length, right.length);
        }
    }

    static Result check(String installed) throws IOException {
        if (Version.parse(installed) == null) throw new IOException("Unknown installed Windows version");
        var connection = (HttpURLConnection) RELEASES.toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(6000);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "Korean-Roman-IME/Windows");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK)
                throw new IOException("GitHub returned HTTP " + connection.getResponseCode());
            try (var body = connection.getInputStream()) {
                byte[] payload = body.readNBytes(LIMIT + 1);
                if (payload.length > LIMIT) throw new IOException("GitHub release list is too large");
                return newer(installed, new String(payload, StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    static Result newer(String installed, String json) {
        Version current = Version.parse(installed);
        if (current == null) throw new IllegalArgumentException("Unknown installed Windows version");
        Release stable = null, prerelease = null;
        Version bestStable = current, bestPrerelease = current;
        for (var item : JsonParser.parseString(json).getAsJsonArray()) {
            if (!item.isJsonObject()) continue;
            JsonObject entry = item.getAsJsonObject();
            String tag = text(entry, "tag_name");
            if (!tag.startsWith(TAG) || !flag(entry, "draft", false)) continue;
            String version = tag.substring(TAG.length());
            Version candidate = Version.parse(version);
            if (candidate == null || candidate.compareTo(candidate.preview() ? bestPrerelease : bestStable) <= 0
                    || !flag(entry, "prerelease", candidate.preview())
                    || !hasInstaller(entry, version)) continue;
            var release = new Release(version, URI.create("https://github.com/" + REPO + "/releases/tag/" + tag));
            if (candidate.preview()) {
                bestPrerelease = candidate;
                prerelease = release;
            } else {
                bestStable = candidate;
                stable = release;
            }
        }
        return new Result(Optional.ofNullable(stable), Optional.ofNullable(prerelease));
    }

    private static boolean hasInstaller(JsonObject entry, String version) {
        var assets = entry.get("assets");
        if (assets == null || !assets.isJsonArray()) return false;
        String expect = "Korean-Roman-IME-Windows-v" + version + "-x64-Setup.exe";
        for (var item : assets.getAsJsonArray()) {
            if (!item.isJsonObject()) continue;
            var asset = item.getAsJsonObject();
            var size = asset.get("size");
            if (expect.equals(text(asset, "name")) && "uploaded".equals(text(asset, "state"))
                    && size != null && size.isJsonPrimitive() && size.getAsJsonPrimitive().isNumber()
                    && size.getAsJsonPrimitive().getAsBigDecimal().signum() > 0) return true;
        }
        return false;
    }

    private static String text(JsonObject object, String key) {
        var value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : "";
    }

    private static boolean flag(JsonObject object, String key, boolean expected) {
        var value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
                && value.getAsBoolean() == expected;
    }
}
