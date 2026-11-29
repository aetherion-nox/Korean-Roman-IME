package io.github.aetherionnox.koreanroman.dict;

import android.app.Application;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class IndexProgressTest {
    @Rule public TemporaryFolder storage = new TemporaryFolder();

    @Test public void spellingAndInflectionsReportTheirOwnProgress() throws Exception {
        Path home = storage.newFolder().toPath();
        Path repo = Path.of(System.getProperty("ime.root"));
        var context = new Application(home, repo.resolve("app/src/main/assets"));
        var index = home.resolve("index.db").toFile();
        var source = repo.resolve("app/src/androidTest/assets/dictionary-test.zip").toFile();
        DictionaryIndex.build(index, source, true, "test", new Pinyin(context), (stage, rows, percent) -> {}, null);

        List<Integer> spelling = new ArrayList<>();
        DictionaryIndex.buildSpelling(index, (stage, rows, percent) -> spelling.add(percent));
        assertEquals(-1, spelling.get(0).intValue());
        assertEquals(100, spelling.get(spelling.size() - 1).intValue());

        List<Integer> inflections = new ArrayList<>();
        DictionaryIndex.buildInflections(index, (stage, rows, percent) -> {
            inflections.add(percent);
            if (percent == 100) assertTrue(rows > 0);
        });
        assertEquals(List.of(-1, 0, 100), inflections);
        try (var ready = new DictionaryIndex(index)) {
            assertFalse(ready.spellingPending());
            assertFalse(ready.inflectionsPending());
        }
    }
}
