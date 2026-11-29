package android.content;

import android.net.Uri;
import java.io.*;
import java.nio.file.*;

public class Context {
    private final File home;
    private final Assets assets;
    public Context(Path home, Path assets) {
        this.home = home.toFile();
        this.assets = new Assets(assets);
    }
    public Context getApplicationContext() { return this; }
    public File getNoBackupFilesDir() { return home; }
    public Assets getAssets() { return assets; }
    public Resolver getContentResolver() { return new Resolver(); }

    public record Assets(Path directory) {
        public InputStream open(String name) throws IOException {
            return new FileInputStream(directory.resolve(name).toFile());
        }
        public String[] list(String name) throws IOException {
            try (var files = Files.list(directory.resolve(name))) {
                return files.map(path -> path.getFileName().toString()).toArray(String[]::new);
            }
        }
    }
    public static class Resolver {
        public InputStream openInputStream(Uri uri) throws IOException { return Files.newInputStream(uri.path()); }
    }
}
