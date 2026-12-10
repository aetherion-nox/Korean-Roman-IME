package io.github.aetherionnox.koreanroman.desktop;

import org.json.JSONArray;
import org.json.JSONObject;
import javax.swing.*;
import java.awt.Desktop;
import java.awt.Component;
import java.net.URI;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;

final class WindowsUpdates {
    private static final String REPO = "aetherion-nox/Korean-Roman-IME";
    private static final Pattern VERSION = Pattern.compile("(?:windows-v)?(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?");
    record Release(String tag, boolean preview, boolean draft, List<String> assets) {
        URI page() { return URI.create("https://github.com/" + REPO + "/releases/tag/" + tag); }
    }
    record Latest(Release stable, Release preview) {}
    static Latest latest(List<Release> releases) {
        Release stable = null, preview = null;
        for (Release r : releases) {
            if (r.draft || !r.tag.startsWith("windows-v")) continue;
            var version = VERSION.matcher(r.tag);
            if (!version.matches() || r.preview != (version.group(4) != null)) continue;
            String exe = "Korean-Roman-IME-Windows-" + r.tag.substring("windows-".length()) + "-x64-Setup.exe";
            if (!r.assets.contains(exe)) continue;
            if (r.preview) { if (preview == null || compare(r.tag, preview.tag) > 0) preview = r; }
            else if (stable == null || compare(r.tag, stable.tag) > 0) stable = r;
        }
        return new Latest(stable, preview);
    }
    static int compare(String left, String right) {
        var a = VERSION.matcher(left); var b = VERSION.matcher(right);
        if (!a.matches() || !b.matches()) throw new IllegalArgumentException("Invalid version");
        for (int i=1; i<=3; i++) { int c = number(a.group(i),b.group(i)); if(c!=0) return c; }
        String x=a.group(4), y=b.group(4);
        if(x==null || y==null) return x==null ? (y==null?0:1) : -1;
        String[] aa=x.split("\\."), bb=y.split("\\.");
        for(int i=0;i<Math.min(aa.length,bb.length);i++) {
            boolean an=aa[i].matches("[0-9]+"), bn=bb[i].matches("[0-9]+");
            int c=an&&bn?number(aa[i],bb[i]):an!=bn?(an?-1:1):aa[i].compareTo(bb[i]);
            if(c!=0) return c;
        }
        return Integer.compare(aa.length,bb.length);
    }
    private static int number(String a,String b) { int n=Integer.compare(a.length(),b.length()); return n!=0?n:a.compareTo(b); }
    private static Latest fetch() throws Exception {
        List<Release> result=new ArrayList<>();
        for(int page=1;page<=10;page++) {
            var connection=(HttpURLConnection)URI.create("https://api.github.com/repos/"+REPO+"/releases?per_page=100&page="+page).toURL().openConnection();
            connection.setConnectTimeout(10000); connection.setReadTimeout(15000);
            connection.setRequestProperty("Accept","application/vnd.github+json");
            connection.setRequestProperty("User-Agent","Korean-Roman-IME-Windows");
            try {
                if(connection.getResponseCode()!=200) throw new java.io.IOException("HTTP "+connection.getResponseCode());
                JSONArray items;
                try(var stream=connection.getInputStream()) { items=new JSONArray(new String(stream.readAllBytes(),StandardCharsets.UTF_8)); }
                for(int i=0;i<items.length();i++) {
                    JSONObject item=items.getJSONObject(i); JSONArray assets=item.optJSONArray("assets");
                    List<String> names=new ArrayList<>();
                    if(assets!=null) for(int j=0;j<assets.length();j++) names.add(assets.getJSONObject(j).getString("name"));
                    result.add(new Release(item.getString("tag_name"),item.optBoolean("prerelease"),item.optBoolean("draft"),names));
                }
                if(items.length()<100) return latest(result);
            } finally { connection.disconnect(); }
        }
        throw new java.io.IOException("Release pagination limit reached");
    }
    private static String describe(Release r,String current,Function<String,String> t) {
        if(r==null) return t.apply("无可用版本");
        return r.tag+" · "+(VERSION.matcher(current).matches()&&compare(r.tag,current)>0?t.apply("有新版本"):t.apply("没有更新"));
    }
    static void show(Component owner,String current,Function<String,String> t) {
        JDialog dialog=new JDialog(SwingUtilities.getWindowAncestor(owner),t.apply("检查更新"),java.awt.Dialog.ModalityType.MODELESS);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        JPanel panel=new JPanel(); panel.setLayout(new BoxLayout(panel,BoxLayout.Y_AXIS));
        JLabel status=new JLabel(t.apply("正在检查更新…"));
        panel.add(status); dialog.add(panel); dialog.pack(); dialog.setLocationRelativeTo(owner); dialog.setVisible(true);
        new SwingWorker<Latest,Void>() {
            protected Latest doInBackground() throws Exception { return fetch(); }
            protected void done() {
                if(!dialog.isDisplayable()) return;
                try {
                    Latest latest=get(); panel.removeAll();
                    addChannel(panel,latest.stable,current,"正式版",t);
                    addChannel(panel,latest.preview,current,"预发布版",t);
                } catch(Exception e) { status.setText(t.apply("检查更新失败，请重试")); }
                dialog.pack();
            }
        }.execute();
    }
    private static void addChannel(JPanel panel,Release release,String current,String channel,Function<String,String> t) {
        JPanel row=new JPanel(); row.add(new JLabel(t.apply(channel)+": "+describe(release,current,t)));
        JButton open=new JButton(t.apply("打开发布页面")); open.setEnabled(release!=null);
        open.addActionListener(e->{ try { Desktop.getDesktop().browse(release.page()); }
            catch(Exception failure) { JOptionPane.showMessageDialog(panel,t.apply("无法打开发布页面")+"\n"+release.page()); } });
        row.add(open); panel.add(row);
    }
}
