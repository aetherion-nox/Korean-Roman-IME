package io.github.aetherionnox.koreanroman;

import android.database.sqlite.SQLiteDatabase;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class StorageRegressionOnDeviceTest {
    @Test public void compactSourceStandaloneHanjaAndInflectionsWorkOnDevice() throws Exception {
        var store = DictionaryStore.get(Fixtures.APP);
        var raw = Fixtures.asset("dictionary-test.db");
        try (var db = SQLiteDatabase.openDatabase(raw.getPath(), null, SQLiteDatabase.OPEN_READWRITE)) {
            db.execSQL("CREATE TABLE unrelated_payload (bytes BLOB)");
            db.execSQL("INSERT INTO unrelated_payload VALUES (zeroblob(2097152))");
        }
        long originalSize = raw.length();
        Fixtures.await("dictionary startup", 20_000, () -> !store.isBusy());
        Fixtures.install(store, raw, 24);
        Fixtures.await("source compressed", 30_000, () ->
                !store.isBusy() && store.storage().source() < originalSize / 4);
        long revision = store.state().revision();
        assertTrue(store.find("hua", Romanizer.Scheme.RR2000, false, true, false, false, revision)
                .stream().anyMatch(hit -> hit.candidate().word().equals("화") && hit.candidate().origin().equals("花")));
        assertTrue(store.find("deureoyo", Romanizer.Scheme.RR2000, true, false, false, true, revision)
                .stream().anyMatch(hit -> hit.candidate().word().equals("듣다") &&
                        hit.channels().stream().anyMatch(channel -> channel.channel().equals("INFLECTED"))));
        assertTrue(raw.delete());
        assertTrue(store.rebuild());
        Fixtures.await("rebuild compressed source", 45_000, () -> !store.isBusy() &&
                store.state().revision() > revision && store.state().error().isEmpty());
        assertEquals(24, store.state().count());
        assertTrue(store.storage().source() < originalSize / 4);
    }
}
