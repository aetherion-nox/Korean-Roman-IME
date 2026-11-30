package android.system;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class Os {
    private Os() {}
    public static void link(String existing, String target) throws ErrnoException {
        try { Files.createLink(Path.of(target), Path.of(existing)); }
        catch (IOException | UnsupportedOperationException error) { throw new ErrnoException(error); }
    }
    public static void rename(String existing, String target) throws ErrnoException {
        try { Files.move(Path.of(existing), Path.of(target), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING); }
        catch (IOException | UnsupportedOperationException error) { throw new ErrnoException(error); }
    }
}
