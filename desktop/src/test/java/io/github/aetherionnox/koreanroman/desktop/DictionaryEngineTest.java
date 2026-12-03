package io.github.aetherionnox.koreanroman.desktop;

import android.net.Uri;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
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

    @Test public void singleHanjaPinyinWorksWithoutAStandaloneEntry() throws Exception {
        Path repo = Path.of(System.getProperty("ime.root"));
        Path home = storage.newFolder().toPath();
        Path assets = storage.newFolder().toPath();
        for (String name : new String[]{"unihan-korean.tsv", "unihan-pinyin.tsv", "unihan-pinyin-single.tsv"})
            Files.copy(repo.resolve("app/src/main/assets").resolve(name), assets.resolve(name));
        Files.writeString(assets.resolve("japanese-exact.tsv"), "hana\t花\n");
        Files.writeString(assets.resolve("japanese-folded.tsv"), "hana\thana\t花\n");
        var dictionary = new Engine(home, assets).dictionary;
        try {
            waitForDictionary(dictionary);
            assertTrue(dictionary.findFastHanja("de", true).stream().anyMatch(hit -> hit.candidate().origin().equals("德")));
            assertTrue(dictionary.findFastHanja("de", false).isEmpty());
            assertTrue(dictionary.findFastHanja("hana", false, true, FuzzyConfig.OFF, null)
                    .stream().anyMatch(hit -> hit.candidate().origin().equals("花")
                            && hit.badges() == DictionaryStore.JAPANESE_BADGE));
            assertTrue(dictionary.findFastHanja("hana", false, false, FuzzyConfig.OFF, null).isEmpty());
            assertTrue(dictionary.importFile(new Uri(repo.resolve("app/src/androidTest/assets/dictionary-test.zip")),
                    "test.zip"));
            waitForDictionary(dictionary);
            long revision = dictionary.state().revision();
            var overlap = dictionary.find("de", Romanizer.Scheme.RR2000, true, true, true,
                    true, false, revision, FuzzyConfig.DEFAULT, null);
            for (String hanja : java.util.List.of("德", "得", "的", "地"))
                assertTrue(hanja, overlap.stream().anyMatch(hit -> hit.candidate().origin().equals(hanja)));
            var expanded = dictionary.findFuzzy("de", Romanizer.Scheme.RR2000, true, true, true, true,
                    revision, FuzzyConfig.DEFAULT, overlap, null);
            for (String hanja : java.util.List.of("德", "得", "的", "地"))
                assertTrue(hanja, expanded.stream().anyMatch(hit -> hit.candidate().origin().equals(hanja)));
            for (boolean exactOnly : new boolean[]{false, true}) {
                for (var item : java.util.Map.of("hua", "花", "shan", "山", "shui", "水").entrySet()) {
                    var hits = dictionary.find(item.getKey(), Romanizer.Scheme.RR2000, false, true, false,
                            false, exactOnly, revision, FuzzyConfig.OFF, null);
                    assertTrue(hits.stream().anyMatch(hit -> hit.exact() && hit.candidate().word().length() == 1
                            && hit.candidate().origin().equals(item.getValue())
                            && hit.badges() == DictionaryStore.PINYIN_BADGE));
                }
            }
            assertTrue(dictionary.find("hua", Romanizer.Scheme.RR2000, false, false,
                    false, true, revision).isEmpty());
            assertTrue(dictionary.saveCustom(0, "화", "花", "flower", true).saved());
            revision = dictionary.state().revision();
            var flower = dictionary.find("huā", Romanizer.Scheme.MOE1959, false, true, false, true, revision)
                    .stream().filter(hit -> hit.candidate().origin().equals("花")).toList();
            assertEquals(1, flower.size());
            assertTrue(flower.get(0).candidate().entryId() < 0);
            assertEquals("flower", flower.get(0).candidate().definition());
            assertTrue(dictionary.find("hana", Romanizer.Scheme.MOE1959, true, false, false, true, true,
                    revision, FuzzyConfig.OFF, null).stream().anyMatch(hit -> hit.candidate().origin().equals("花")
                    && hit.badges() == DictionaryStore.JAPANESE_BADGE));
        } finally {
            dictionary.close();
        }
    }

    @Test public void desktopLookupHonorsLiveFuzzySettingsAndKeepsExactCandidates() throws Exception {
        Path repo = Path.of(System.getProperty("ime.root"));
        Path home = storage.newFolder().toPath();
        Engine engine = new Engine(home, repo.resolve("app/src/main/assets"));
        var before = new java.util.HashMap<String, String>();
        java.util.function.BiConsumer<String, Boolean> set = (key, enabled) -> {
            if (!before.containsKey(key)) before.put(key, engine.settings.get(key, null));
            engine.settings.putBoolean(key, enabled);
        };
        try {
            waitForDictionary(engine.dictionary);
            assertTrue(engine.dictionary.saveCustom(0, "컴퓨터", "computer", "", true).saved());
            assertTrue(engine.dictionary.saveCustom(0, "전화", "telephone", "", true).saved());
            set.accept(FuzzyConfig.MASTER, true);
            set.accept(FuzzyConfig.ENGLISH, true);
            set.accept(FuzzyConfig.SOUND, false);
            set.accept(FuzzyConfig.PREFIX, false);
            set.accept(FuzzyConfig.EQUIVALENTS, false);
            set.accept(FuzzyConfig.SPELL, true);
            for (var rule : FuzzyConfig.Rule.values())
                if (rule.group.equals(FuzzyConfig.SPELL)) set.accept(rule.key(), rule == FuzzyConfig.Rule.SWAP);
            assertTrue(engine.query("comptuer", -1, false, "").options().stream().anyMatch(x -> x.output().equals("컴퓨터")));
            set.accept(FuzzyConfig.Rule.SWAP.key(), false);
            long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
            while (engine.query("comptuer", -1, false, "").options().stream().anyMatch(x -> x.output().equals("컴퓨터"))
                    && System.nanoTime() < until) Thread.sleep(5);
            assertFalse(engine.query("comptuer", -1, false, "").options().stream().anyMatch(x -> x.output().equals("컴퓨터")));
            assertTrue(engine.query("computer", -1, false, "").options().stream().anyMatch(x -> x.output().equals("컴퓨터")));
        } finally {
            before.forEach((key, value) -> { if (value == null) engine.settings.remove(key); else engine.settings.put(key, value); });
            engine.dictionary.close();
        }
    }

    @Test public void customSeparatorsUseCanonicalBoundariesButPreserveTheOriginalRomanCandidate() throws Exception {
        Path repo = Path.of(System.getProperty("ime.root"));
        Path home = storage.newFolder().toPath();
        SeparationKeys.parse("/;").save(home);
        Engine engine = new Engine(home, repo.resolve("app/src/main/assets"));
        try {
            var result = engine.query("ga/na", -1, false, "", false, false);
            assertEquals("가나", result.composition());
            assertTrue(result.options().stream().anyMatch(x -> x.output().equals("ga/na")));
            var jamo = engine.query("g/g", -1, false, "", false, false, true, false);
            assertEquals("ㄱㄱ", jamo.composition());
            assertTrue(jamo.options().stream().anyMatch(x -> x.output().equals("g/g")));
        } finally {
            engine.dictionary.close();
        }
    }

    @Test public void directCodaModeSharesRomanAliasesAndKeepsPureVariantsInMenu() throws Exception {
        Path repo = Path.of(System.getProperty("ime.root"));
        Engine engine = new Engine(storage.newFolder().toPath(), repo.resolve("app/src/main/assets"));
        var prefs = engine.settings;
        String oldMode = prefs.get("rrCodaMode", null);
        boolean oldMoe = prefs.getBoolean("moe", false);
        try {
            prefs.putBoolean("moe", false);
            prefs.put("rrCodaMode", Romanizer.CodaMode.DIRECT.name());
            waitForDictionary(engine.dictionary);
            assertTrue(engine.dictionary.saveCustom(0, "한국", "韓國", "Korea", true).saved());
            assertTrue(engine.dictionary.saveCustom(0, "곶", "串", "cape", true).saved());
            long revision = engine.dictionary.state().revision();
            for (String raw : new String[]{"hanguk", "hangug", "got", "god"}) {
                String expected = raw.startsWith("han") ? "韓國" : "串";
                var hits = engine.dictionary.find(raw, Romanizer.Scheme.RR2000, true, false, false,
                        false, true, revision, FuzzyConfig.OFF, null, true);
                assertTrue(raw, hits.stream().anyMatch(hit -> hit.exact() && hit.candidate().origin().equals(expected)));
            }
            for (String raw : new String[]{"hanguk", "hangug"}) {
                var rows = engine.query(raw, -1, false, "");
                assertEquals("한국", rows.composition());
                assertEquals("한국", rows.options().get(0).output());
                assertTrue(rows.options().stream().anyMatch(row -> row.label().contains("韓國")));
                assertEquals(raw.equals("hanguk") ? "한궄" : raw, rows.options().get(1).output());
                if (raw.equals("hanguk")) assertEquals(raw, rows.options().get(2).output());
                assertFalse(rows.options().stream().anyMatch(row -> row.output().equals("한굯")));
                var menu = engine.query(raw, 0, true, rows.options().get(0).label());
                assertTrue(menu.options().stream().anyMatch(row -> row.output().equals("한궄")));
            }
        } finally {
            prefs.putBoolean("moe", oldMoe);
            if (oldMode == null) prefs.remove("rrCodaMode"); else prefs.put("rrCodaMode", oldMode);
            engine.dictionary.close();
        }
    }

    @Test public void directCodaDictionarySearchSharesExactPrefixAndInfixWithoutFuzzy() throws Exception {
        Path repo = Path.of(System.getProperty("ime.root"));
        var dictionary = new Engine(storage.newFolder().toPath(), repo.resolve("app/src/main/assets")).dictionary;
        try {
            waitForDictionary(dictionary);
            assertTrue(dictionary.saveCustom(0, "한국", "韓國", "exact", true).saved());
            assertTrue(dictionary.saveCustom(0, "한국어", "韓國語", "prefix", true).saved());
            assertTrue(dictionary.saveCustom(0, "신한국어", "新韓國語", "infix", true).saved());
            assertTrue(dictionary.saveCustom(0, "압악", "壓惡", "exact", true).saved());
            assertTrue(dictionary.saveCustom(0, "압악기", "壓惡器", "prefix", true).saved());
            assertTrue(dictionary.saveCustom(0, "신압악기", "新壓惡器", "infix", true).saved());
            long revision = dictionary.state().revision();
            for (String raw : new String[]{"hanguk", "hangug", "ap-ak", "ab-ak", "ap-ag", "ab-ag"}) {
                String[] origins = raw.startsWith("han")
                        ? new String[]{"韓國", "韓國語", "新韓國語"}
                        : new String[]{"壓惡", "壓惡器", "新壓惡器"};
                var hits = dictionary.find(raw, Romanizer.Scheme.RR2000, true, false, false,
                        false, false, revision, FuzzyConfig.OFF, null, true);
                for (String origin : origins)
                    assertTrue(raw + ": " + origin, hits.stream().anyMatch(hit -> hit.candidate().origin().equals(origin)));
                var exact = dictionary.find(raw, Romanizer.Scheme.RR2000, true, false, false,
                        false, true, revision, FuzzyConfig.OFF, null, true);
                assertTrue(raw, exact.stream().anyMatch(hit -> hit.exact() && hit.candidate().origin().equals(origins[0])));
                assertFalse(raw, exact.stream().anyMatch(hit -> hit.candidate().origin().equals(origins[1])
                        || hit.candidate().origin().equals(origins[2])));
            }
        } finally {
            dictionary.close();
        }
    }

    @Test public void compressedSqliteSourceSurvivesRestartAndRebuild() throws Exception {
        Path repo = Path.of(System.getProperty("ime.root"));
        Path home = storage.newFolder().toPath();
        Path assets = repo.resolve("app/src/main/assets");
        Path sqlite = storage.newFolder().toPath().resolve("test.db");
        Files.copy(repo.resolve("app/src/androidTest/assets/dictionary-test.db"), sqlite);
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + sqlite);
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE unrelated_payload (bytes BLOB)");
            statement.execute("INSERT INTO unrelated_payload VALUES (zeroblob(2097152))");
        }
        var dictionary = new Engine(home, assets).dictionary;
        try {
            waitForDictionary(dictionary);
            assertTrue(dictionary.importFile(new Uri(sqlite), "test.db"));
            waitForDictionary(dictionary);
            assertEquals(24, dictionary.state().count());
            assertTrue(dictionary.storage().source() < Files.size(sqlite) / 4);
            assertTrue(dictionary.saveCustom(0, "화", "花", "flower", true).saved());
        } finally {
            dictionary.close();
        }
        long originalBytes = Files.size(sqlite);
        Files.delete(sqlite);
        var reopened = new Engine(home, assets).dictionary;
        try {
            waitForDictionary(reopened);
            assertTrue(reopened.rebuild());
            waitForDictionary(reopened);
            assertEquals(24, reopened.state().count());
            assertEquals(0, reopened.storage().other());
            assertTrue(reopened.storage().source() < originalBytes / 4);
            assertEquals("flower", reopened.listCustom("", 0, 10).get(0).definition());
            assertTrue(reopened.find("deureoyo", Romanizer.Scheme.RR2000, true, false,
                    false, true, reopened.state().revision()).stream().anyMatch(hit ->
                    hit.candidate().word().equals("듣다") && hit.channels().stream()
                            .anyMatch(channel -> channel.channel().equals("INFLECTED"))));
        } finally {
            reopened.close();
        }
    }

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
