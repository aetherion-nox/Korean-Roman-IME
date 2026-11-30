package io.github.aetherionnox.koreanroman.desktop;

import android.net.Uri;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import static org.junit.Assert.*;

public class DictionaryEngineTest {
    @Rule public TemporaryFolder storage = new TemporaryFolder();

    @Test public void sameIndexAndJsonAsAndroid() throws Exception {
        Path repo = Path.of(System.getProperty("ime.root"));
        Path home = storage.newFolder().toPath();
        Path assets = repo.resolve("app/src/main/assets");
        Engine engine = new Engine(home, assets);
        try {
            waitForDictionary(engine.dictionary);
            Engine.Result offline = engine.query("hada", -1, false, "");
            assertEquals("하다", offline.composition());
            assertTrue(engine.query("hada", 0, true, offline.options().get(0).label())
                    .options().stream().anyMatch(option -> option.output().equals("해요")));
            var forms = engine.query("hada", 0, true, offline.options().get(0).label(), true, true).options();
            assertTrue(forms.stream().anyMatch(option -> option.output().equals("해요")));
            assertTrue(forms.stream().noneMatch(option -> option.label().startsWith("谚文")));
            assertTrue(engine.query("hada", 0, true, "过期候选", true, true).options().isEmpty());
            var grid = engine.query("hada", 0, true, "하다", true, false, false, true, true);
            assertEquals(Conjugator.Style.POLITE.label, grid.preferredStyle());
            assertEquals(java.util.Arrays.stream(Conjugator.Style.values()).map(style -> style.label).toList(),
                    grid.options().stream().map(Engine.Option::style).distinct().toList());
            assertTrue(grid.options().stream().anyMatch(option -> option.style().equals(Conjugator.Style.POLITE.label)
                    && option.label().equals("过去形 · 했어요")));
            assertTrue(grid.options().stream().anyMatch(option -> option.style().equals(Conjugator.Style.FORMAL.label)
                    && option.label().equals("过去形 · 했습니다")));
            var politeRows = grid.options().stream().filter(option -> option.style().equals(Conjugator.Style.POLITE.label))
                    .map(Engine.Option::label).toList();
            int present = politeRows.indexOf("现在形 · 해요");
            assertTrue(present >= 0);
            assertEquals("现在形（敬语） · 하세요", politeRows.get(present + 1));
            int past = politeRows.indexOf("过去形 · 했어요");
            assertTrue(past >= 0);
            assertEquals("过去形（敬语） · 하셨어요", politeRows.get(past + 1));
            assertEquals(1L, politeRows.stream().filter(label -> label.equals("基本形 · 하다")).count());
            assertEquals("Past (honorific) · 하셨어요", UiText.ENGLISH.candidateLabel(
                    new Engine.Option(politeRows.get(past + 1), "하셨어요", Conjugator.Style.POLITE.label)));
            assertEquals("連体形 · 過去 · 한", UiText.JAPANESE.candidateLabel(
                    new Engine.Option("定语形 · 过去 · 한", "한", Conjugator.Style.POLITE.label)));
            assertEquals("Origin · A · B", UiText.ENGLISH.candidateLabel(new Engine.Option("词源 · A · B", "A · B")));
            assertEquals("색인 완료", UiText.KOREAN.text("索引就绪"));
            assertEquals(UiText.TRADITIONAL, UiText.automatic(java.util.Locale.forLanguageTag("zh-Hant")));
            assertEquals(UiText.ENGLISH, UiText.automatic(java.util.Locale.GERMAN));

            var noun = engine.query("bada", -1, false, "");
            assertTrue(engine.query("bada", 0, true, noun.options().get(0).label(), true, true).options().isEmpty());
            assertTrue(engine.query("hada", 0, true, offline.options().get(0).label(), true, false,
                    false, true).options().stream().anyMatch(option -> option.output().equals("해요")));
            assertTrue(engine.query("bada", 0, true, noun.options().get(0).label(), true, false,
                    false, true).options().isEmpty());
            assertTrue(engine.query("bada", 0, true, noun.options().get(0).label(), true, false,
                    false, true, true).options().isEmpty());
            assertEquals(Romanizer.standalone("gada", Romanizer.Scheme.RR2000),
                    engine.query("gada", -1, false, "", false, false, true, false).composition());
            Engine.Result ending = engine.query("da", -1, false, "");
            assertTrue(engine.query("da", 0, true, ending.options().get(0).label())
                    .options().stream().anyMatch(option -> option.output().equals("으니까")));
            assertTrue(engine.query("da", 0, true, ending.options().get(0).label(), true, true)
                    .options().stream().anyMatch(option -> option.output().equals("으니까")));

            var endingGrid = engine.query("da", 0, true, "다", true, false, false, true, true);
            assertTrue(endingGrid.options().stream().anyMatch(option -> option.output().equals("으니까")));
            assertTrue(endingGrid.options().stream().allMatch(option -> option.style().isEmpty()));

            Path source = repo.resolve("app/src/androidTest/assets/dictionary-test.zip");
            assertTrue(engine.dictionary.importFile(new Uri(source), "test.zip"));
            waitForDictionary(engine.dictionary);
            assertEquals(24, engine.dictionary.state().count());
            var storage = engine.dictionary.storage();
            assertEquals(Files.size(source), storage.source());
            assertTrue(storage.index() > 0);
            assertEquals(0L, storage.other());
            assertTrue(engine.query("jingji", -1, false, "").options().stream()
                    .anyMatch(option -> option.output().equals("경제")));
            var sourced = engine.query("jingji", -1, false, "").options().stream()
                    .filter(option -> option.label().startsWith("경제 · ")).findFirst().orElseThrow();
            var originGrid = engine.query("jingji", 0, true, sourced.label(), true, false, false, true, true);
            assertTrue(originGrid.options().stream().anyMatch(option -> option.label().startsWith("词源 · ")));
            assertTrue(originGrid.options().stream().allMatch(option -> option.style().isEmpty()));
            long revision = engine.dictionary.state().revision();
            assertTrue(engine.dictionary.find("deureoyo", Romanizer.Scheme.RR2000, true,
                    false, false, true, revision).stream().anyMatch(hit ->
                    hit.candidate().word().equals("듣다") && hit.channels().stream()
                            .anyMatch(channel -> channel.channel().equals("INFLECTED"))));

            String json = """
                    {"version":1,"entries":[
                      {"prototype":"공부하다","origin":"工夫하다"},
                      {"prototype":"공부","origin":"工"}
                    ]}
                    """;
            try (var input = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))) {
                var imported = engine.dictionary.importCustom(input, false);
                assertEquals(1, imported.added());
                assertEquals(1, imported.issues().size());
            }
            var data = new ByteArrayOutputStream();
            engine.dictionary.exportCustom(data);
            var output = new JSONObject(data.toString(StandardCharsets.UTF_8));
            assertEquals(1, output.getInt("version"));
            var item = output.getJSONArray("entries").getJSONObject(0);
            assertEquals("공부하다", item.getString("prototype"));
            assertEquals("工夫하다", item.getString("origin"));
            assertFalse(item.has("part_of_speech"));
            var options = engine.dictionary.find("gongbuhaeyo", Romanizer.Scheme.RR2000, true, false,
                    false, true, engine.dictionary.state().revision());
            assertTrue(options.stream().anyMatch(hit -> hit.candidate().entryId() < 0));
        } finally {
            engine.dictionary.close();
        }

        Path dictionaries = home.resolve("dictionaries");
        Path pointer = dictionaries.resolve("active");
        String oldGeneration = Files.readString(pointer);
        Path index = dictionaries.resolve(oldGeneration).resolve("index.db");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + index);
             var statement = connection.createStatement()) {
            try (var schema = statement.executeQuery(
                    "SELECT sql FROM sqlite_master WHERE name='lookup'")) {
                assertTrue(schema.next());
                assertTrue(schema.getString(1).contains("WITHOUT ROWID"));
            }
            try (var duplicate = statement.executeQuery(
                    "SELECT 1 FROM sqlite_master WHERE name='lookup_prefix'")) {
                assertFalse(duplicate.next());
            }
            statement.execute("PRAGMA user_version = 0");
        }
        Engine reopened = new Engine(home, assets);
        try {
            waitForDictionary(reopened.dictionary);
            assertNotEquals(oldGeneration, Files.readString(pointer));
            assertEquals(24, reopened.dictionary.state().count());
            assertTrue(reopened.query("deureoyo", -1, false, "").options().stream()
                    .anyMatch(option -> option.output().equals("듣다")));
            assertEquals("공부하다", reopened.dictionary.listCustom("", 0, 20).get(0).prototype());
            assertTrue(reopened.dictionary.remove());
            waitForDictionary(reopened.dictionary);
            assertEquals(1, reopened.dictionary.listCustom("", 0, 20).size());
        } finally {
            reopened.dictionary.close();
        }
    }

    private static void waitForDictionary(DictionaryStore dictionary) throws Exception {
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (dictionary.isBusy() && System.nanoTime() < deadline) Thread.sleep(50);
        assertFalse("Dictionary didn't become ready", dictionary.isBusy());
        assertEquals("", dictionary.state().error());
    }
}
