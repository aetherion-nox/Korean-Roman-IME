package android.util;

import java.io.*;
import java.nio.file.*;

public final class AtomicFile {
    private final File base;
    private final Path temporary;
    public AtomicFile(File base) {
        this.base = base;
        temporary = base.toPath().resolveSibling(base.getName() + ".new");
    }
    public File getBaseFile() { return base; }
    public byte[] readFully() throws IOException {
        try (var input = new FileInputStream(base)) { return input.readAllBytes(); }
    }
    public FileOutputStream startWrite() throws IOException {
        Files.createDirectories(temporary.getParent());
        return new FileOutputStream(temporary.toFile());
    }
    public void finishWrite(FileOutputStream output) throws IOException {
        try (output) { output.getFD().sync(); }
        Files.move(temporary, base.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
    public void failWrite(FileOutputStream output) {
        try { output.close(); } catch (IOException ignored) {}
        try { Files.deleteIfExists(temporary); } catch (IOException ignored) {}
    }
    public void delete() {
        try {
            Files.deleteIfExists(temporary);
            Files.deleteIfExists(base.toPath());
        } catch (IOException error) { throw new UncheckedIOException(error); }
    }
}
