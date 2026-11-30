package io.github.aetherionnox.koreanroman.dict;

import android.system.ErrnoException;
import android.system.Os;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.Deflater;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** The durable source is either the imported file or a lossless gzip of its SQLite bytes. */
final class DictionarySourceArchive {
    private static final int BUFFER = 128 * 1024;
    private static final long MIN_COMPRESS_SIZE = 1024L * 1024;
    private static final byte[] SQLITE = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);

    private DictionarySourceArchive() {}

    static boolean isZip(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] header = new byte[SQLITE.length];
            int read = in.read(header);
            if (read == header.length && java.util.Arrays.equals(header, SQLITE)) return false;
            if (read >= 4 && header[0] == 'P' && header[1] == 'K' && header[2] == 3 && header[3] == 4)
                return true;
        }
        throw new IOException("请选择官方 JSON ZIP 或解压后的 hanja_dict.db");
    }

    static File expanded(File directory) { return new File(directory, "source.sqlite"); }

    static File openForBuild(File directory, DictionaryIndex.Progress progress) throws IOException {
        File source = new File(directory, "source");
        try (FileInputStream in = new FileInputStream(source)) {
            if (in.read() != 0x1f || in.read() != 0x8b) return source;
        }
        File output = expanded(directory);
        if (output.isFile()) return output;
        File partial = new File(directory, "source.sqlite.part");
        progress.update("解压词典原件", 0, -1);
        try {
            try (FileInputStream compressed = new FileInputStream(source);
                 InputStream in = new GZIPInputStream(compressed, BUFFER);
                 FileOutputStream out = new FileOutputStream(partial)) {
                transfer(in, out, 0, progress);
                out.getFD().sync();
            }
            if (isZip(partial)) throw new IOException("词典原件应为 SQLite 数据库");
            replace(partial, output);
            return output;
        } finally {
            partial.delete();
        }
    }

    static void compact(File directory, DictionaryIndex.Progress progress) {
        File source = new File(directory, "source");
        long originalSize = source.length();
        File partial = new File(directory, "source.gz.part");
        partial.delete();
        if (originalSize < MIN_COMPRESS_SIZE) return;
        try (FileInputStream in = new FileInputStream(source)) {
            byte[] header = new byte[SQLITE.length];
            if (in.read(header) != SQLITE.length || !java.util.Arrays.equals(header, SQLITE)) return;
            progress.update("压缩词典原件", 0, 0);
            try (FileOutputStream out = new FileOutputStream(partial);
                 GZIPOutputStream zip = new GZIPOutputStream(out, BUFFER) {
                     { def.setLevel(Deflater.BEST_SPEED); }
                 }) {
                zip.write(header);
                transfer(in, zip, originalSize, progress);
                zip.finish();
                out.getFD().sync();
            }
        } catch (IOException | RuntimeException failure) {
            android.util.Log.w("RomanIME", "Could not compress dictionary source", failure);
            partial.delete();
            return;
        }
        try {
            if (partial.length() <= originalSize - originalSize / 20) replace(partial, source);
        } catch (IOException failure) {
            android.util.Log.w("RomanIME", "Could not replace dictionary source with archive", failure);
        } finally {
            partial.delete();
        }
    }

    private static void transfer(InputStream in, java.io.OutputStream out, long total,
                                 DictionaryIndex.Progress progress) throws IOException {
        byte[] buffer = new byte[BUFFER];
        long read = 0;
        int percent = 0;
        for (int count; (count = in.read(buffer)) != -1;) {
            out.write(buffer, 0, count);
            read += count;
            if (total > 0) {
                int next = (int) Math.min(99, read * 100L / total);
                if (next > percent) {
                    percent = next;
                    progress.update("压缩词典原件", 0, percent);
                }
            }
        }
    }

    private static void replace(File from, File to) throws IOException {
        try {
            Os.rename(from.getPath(), to.getPath());
        } catch (ErrnoException failure) {
            throw new IOException("无法保存词典原件", failure);
        }
    }
}
