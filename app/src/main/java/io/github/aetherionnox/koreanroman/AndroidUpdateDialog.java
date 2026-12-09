package io.github.aetherionnox.koreanroman;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.Button;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import javax.net.ssl.HttpsURLConnection;

final class AndroidUpdateDialog {
    private final Activity activity;
    private final UiLanguage language;

    AndroidUpdateDialog(Activity activity, UiLanguage language) {
        this.activity = activity;
        this.language = language;
    }

    String label() {
        return text("检查更新", "檢查更新", "Check for updates", "更新を確認", "업데이트 확인");
    }

    void check(Button button, String installed) {
        button.setEnabled(false);
        button.setText(text("正在检查更新…", "正在檢查更新…", "Checking for updates…", "更新を確認中…", "업데이트 확인 중…"));
        new Thread(() -> {
            try {
                AndroidReleases.Latest latest = fetch();
                activity.runOnUiThread(() -> {
                    if (reset(button)) show(installed, latest);
                });
            } catch (Exception unavailable) {
                activity.runOnUiThread(() -> {
                    if (reset(button)) error(text("无法检查更新，请稍后重试。", "無法檢查更新，請稍後重試。", "Could not check for updates. Try again later.",
                            "更新を確認できませんでした。後でもう一度お試しください。", "업데이트를 확인하지 못했습니다. 나중에 다시 시도하세요."));
                });
            }
        }, "android-release-check").start();
    }

    private boolean reset(Button button) {
        if (activity.isFinishing() || activity.isDestroyed()) return false;
        button.setText(label());
        button.setEnabled(true);
        return true;
    }

    private void show(String installed, AndroidReleases.Latest latest) {
        String stable = text("正式版", "正式版", "Stable", "正式版", "정식 버전");
        String preview = text("预发布版", "預發行版", "Prerelease", "プレリリース版", "시험판");
        var builder = new AlertDialog.Builder(activity)
                .setTitle(label())
                .setMessage(text("当前版本：", "目前版本：", "Installed: ", "インストール済み：", "설치된 버전: ") + installed
                        + "\n\n" + row(stable, latest.stable(), installed)
                        + "\n" + row(preview, latest.preview(), installed));
        // Display both channels regardless of the installed channel; open only on a deliberate tap.
        if (latest.stable() != null) builder.setPositiveButton(
                text("正式版页面", "正式版頁面", "Stable page", "正式版ページ", "정식 버전 페이지"),
                (dialog, which) -> open(latest.stable()));
        if (latest.preview() != null) builder.setNeutralButton(
                text("预发布版页面", "預發行版頁面", "Prerelease page", "プレリリースページ", "시험판 페이지"),
                (dialog, which) -> open(latest.preview()));
        builder.setNegativeButton(android.R.string.cancel, null).show();
    }

    private String row(String channel, AndroidReleases.Release release, String installed) {
        if (release == null)
            return channel + ": " + text("未找到", "未找到", "Not found", "見つかりません", "없음");
        return channel + ": " + release.tag() + " (" + (AndroidReleases.isNewer(release, installed)
                ? text("有新版本", "有新版本", "update available", "新しいバージョンあり", "새 버전 있음")
                : text("不高于当前版本", "不高於目前版本", "not newer", "新しいバージョンなし", "설치된 버전보다 최신 아님")) + ")";
    }

    private void open(AndroidReleases.Release release) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.page()))
                    .addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException unavailable) {
            error(text("没有可打开此链接的浏览器。", "沒有可開啟此連結的瀏覽器。", "No browser can open this link.",
                    "リンクを開けるブラウザーがありません。", "링크를 열 수 있는 브라우저가 없습니다."));
        }
    }

    private void error(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    private String text(String zh, String tw, String en, String ja, String ko) {
        return switch (language) {
            case SIMPLIFIED -> zh;
            case TRADITIONAL -> tw;
            case ENGLISH -> en;
            case JAPANESE -> ja;
            case KOREAN -> ko;
        };
    }

    private static AndroidReleases.Latest fetch() throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection) new URL("https://api.github.com/repos/"
                + AndroidReleases.REPOSITORY + "/releases?per_page=50").openConnection();
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("User-Agent", "Korean-Roman-IME-Android-Update-Check");
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        connection.setInstanceFollowRedirects(false);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("Release feed unavailable");
            StringBuilder json = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                char[] buffer = new char[8192];
                int n;
                while ((n = reader.read(buffer)) != -1) {
                    if (json.length() + n > 4 * 1024 * 1024) throw new IOException("Release feed is too large");
                    json.append(buffer, 0, n);
                }
            }
            var releases = new ArrayList<AndroidReleases.Release>();
            JSONArray entries = new JSONArray(json.toString());
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.getJSONObject(i);
                var names = new ArrayList<String>();
                JSONArray assets = entry.optJSONArray("assets");
                if (assets != null) {
                    for (int j = 0; j < assets.length(); j++) {
                        JSONObject asset = assets.getJSONObject(j);
                        if ("uploaded".equals(asset.optString("state")) && asset.optLong("size", 0) > 0)
                            names.add(asset.optString("name"));
                    }
                }
                releases.add(new AndroidReleases.Release(entry.optString("tag_name"),
                        entry.optBoolean("prerelease"), entry.optBoolean("draft"), names));
            }
            return AndroidReleases.latest(releases);
        } finally {
            connection.disconnect();
        }
    }
}
