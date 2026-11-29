package android.app;

import android.content.Context;
import java.nio.file.Path;

public final class Application extends Context {
    public Application(Path home, Path assets) { super(home, assets); }
}
