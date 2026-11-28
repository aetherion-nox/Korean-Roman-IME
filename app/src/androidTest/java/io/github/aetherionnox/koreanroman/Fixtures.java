package io.github.aetherionnox.koreanroman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;

import androidx.test.platform.app.InstrumentationRegistry;

import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.function.BooleanSupplier;

final class Fixtures {
    private Fixtures() {}

    static final Context APP = InstrumentationRegistry.getInstrumentation().getTargetContext();

    static File asset(String name) throws Exception {
        File destination = new File(APP.getCacheDir(), name);
        try (InputStream in = InstrumentationRegistry.getInstrumentation().getContext().getAssets().open(name);
             FileOutputStream out = new FileOutputStream(destination)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
        return destination;
    }

    static DictionaryStore.State install(DictionaryStore store, File source, int expected) {
        await("previous initialization", 5_000, () -> store.state().phase().isEmpty());
        long revision = store.state().revision();
        assertTrue(store.importFile(Uri.fromFile(source), source.getName()));
        await("import " + source.getName(), 1_500_000, () -> {
            DictionaryStore.State state = store.state();
            return state.phase().isEmpty() && (state.revision() > revision || !state.error().isEmpty());
        });
        DictionaryStore.State state = store.state();
        assertEquals(state.error(), "", state.error());
        if (expected > 0) assertEquals(expected, state.count());
        return state;
    }

    static void await(String name, long timeout, BooleanSupplier result) {
        long start = SystemClock.elapsedRealtime();
        while (!result.getAsBoolean() && SystemClock.elapsedRealtime() - start < timeout)
            SystemClock.sleep(60);
        assertTrue(name, result.getAsBoolean());
    }
}
