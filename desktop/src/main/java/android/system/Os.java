package android.system;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Os {
    private Os() {}
    public static void link(String existing, String target) throws ErrnoException {
        try { Files.createLink(Path.of(target), Path.of(existing)); }
        catch (IOException | UnsupportedOperationException error) { throw new ErrnoException(error); }
    }
}
