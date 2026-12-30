package io.github.aetherionnox.koreanroman.dict;

import android.app.Application;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import java.nio.file.*;
import java.util.*;

/** Run against the same prepared release index in two separate JVMs, bypassing the final-result LRU. */
public class LookupLatency {
    static List<DictionaryStore.Hit> hits(List<DictionaryIndex.Match> matches) {
        List<DictionaryStore.Hit> result = new ArrayList<>();
        for (var m : matches) {
            List<DictionaryStore.ChannelMatch> evidence = new ArrayList<>();
            m.channels().forEach((channel, q) -> evidence.add(
                    new DictionaryStore.ChannelMatch(channel.name(), q.tier(), q.position())));
            result.add(new DictionaryStore.Hit(m.candidate(), m.exact(), m.badges(), evidence));
        }
        return result;
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]).toAbsolutePath();
        var context = new Application(dir, dir.resolve("assets"));
        boolean scale = args.length > 2;
        var index = dir.resolve(scale ? "large.db" : "lookup.db").toFile();
        var data = new Pinyin(context);
        var jp = JapaneseReadings.prepare(context, dir.toFile());
        var hanja = new SingleHanja(context);
        if (!index.exists()) {
            int size = DictionaryIndex.build(index, dir.resolve("hanja_dict.db").toFile(), false,
                    "release", data, (stage,n,p) -> {}, null);
            // Add distinct, longer Korean entries under common prefixes. This
            // stresses growing posting lists, not an additional linguistic corpus.
            if (scale) {
                try (var writer = DictionaryIndex.openWriter(index)) {
                    writer.beginTransactionNonExclusive();
                    try {
                        for (int i = 1; i <= 4; i++) {
                            int offset = i * size;
                            String suffix = List.of("", "수", "자", "문", "인").get(i);
                            String latin = List.of("", "su", "ja", "mun", "in").get(i);
                            writer.execSQL("INSERT INTO words SELECT id+" + offset + ",word||'" + suffix
                                    + "','',homonym,target,language,definition,native_status,source_key,'',senses,'[]'"
                                    + " FROM words WHERE id<=" + size);
                            writer.execSQL("INSERT INTO variants SELECT id+" + offset
                                    + ",0,'[]' FROM words WHERE id<=" + size);
                            writer.execSQL("INSERT OR IGNORE INTO lookup SELECT kind,key||'" + latin
                                    + "',weight,entry+" + offset + ",0 FROM lookup WHERE kind IN (0,1,3) AND entry<=" + size);
                            writer.execSQL("INSERT OR IGNORE INTO lookup SELECT kind,key||'" + suffix
                                    + "',weight,entry+" + offset + ",0 FROM lookup WHERE kind=5 AND entry<=" + size);
                        }
                        writer.execSQL("UPDATE metadata SET words=" + (size * 5));
                        writer.setTransactionSuccessful();
                    } finally {
                        writer.endTransaction();
                    }
                }
                size *= 5;
            }
            System.out.println("Indexed " + size + " entries");
            DictionaryIndex.buildSpelling(index, data, (stage,n,p) -> {});
            DictionaryIndex.buildInflections(index, (stage,n,p) -> {});
        }
        if (args[1].equals("prepare")) return;
        List<String> inputs = List.of("a","b","s","h","g","k","d","w","i","y","n","t","m","j",
                "an","ng","ha","de","da","ge","eu","bs","si","ga","go","yi","ll","ji","zh","to",
                "han","hang","hangu","hanguk","gim","gamsa","sigan","hua","jingji","tou","toutong",
                "zhongguo","computer","coffee","piping","kankoku","taberu","hada","meogeoyo","guk",
                "다","가","학교","경제","經濟","ap-ag","zzzz");
        if (scale) {
            inputs = new ArrayList<>(inputs);
            for (char c = 'a'; c <= 'z'; c++) {
                if (!inputs.contains(String.valueOf(c))) inputs.add(String.valueOf(c));
            }
        }
        List<String> snapshot = new ArrayList<>();
        var scheme = Romanizer.Scheme.RR2000;
        try (var db = new DictionaryIndex(index, data)) {
            try {
                long start = System.nanoTime();
                var prepare = DictionaryIndex.class.getDeclaredMethod("prepareShortIndex",
                        java.io.File.class, android.content.Context.class);
                prepare.invoke(db,index,context);
                System.out.println("Short index preparation ms " + (System.nanoTime() - start) / 1e6);
            } catch (NoSuchMethodException baseline) {
                if (!args[1].equals("baseline")) throw baseline;
            }
            // Preserve the original first four passes. Pool another eight
            // to avoid interpreting one JIT/GC-affected pass as steady state.
            int samples = inputs.size();
            long[] steady = new long[8 * samples];
            for (int pass = 0; pass < 12; pass++) {
                long[] normal = new long[inputs.size()], fuzzy = new long[inputs.size()];
                int i = 0;
                for (String input : inputs) {
                    long start = System.nanoTime();
                    var standard = hits(DictionaryIndex.searchAll(input,scheme,true,true,true,false,
                            FuzzyConfig.DEFAULT,jp,hanja,null,true,db));
                    long mid = System.nanoTime();
                    var complete = hits(DictionaryIndex.searchFuzzyAll(input,scheme,true,true,true,
                            FuzzyConfig.DEFAULT,standard,jp,null,db));
                    long end = System.nanoTime();
                    normal[i] = mid-start;
                    fuzzy[i] = end-mid;
                    if (pass == 3) System.out.printf(Locale.ROOT, "Warm %s %-10s normal %.2f fuzzy %.2f ms%n",
                            args[1],input,normal[i]/1e6,fuzzy[i]/1e6);
                    if (pass == 11 && !snapshot.get(i).equals(input + "\t" + standard + "\t" + complete))
                        throw new AssertionError("Cached lookup changed result for " + input);
                    if (pass == 0) {
                        snapshot.add(input + "\t" + standard + "\t" + complete);
                        System.out.printf(Locale.ROOT, "Cold %s %-10s normal %.2f fuzzy %.2f ms%n",
                                args[1],input,normal[i]/1e6,fuzzy[i]/1e6);
                    }
                    i++;
                }
                long[] total = new long[normal.length];
                for (i = 0; i < total.length; i++) total[i] = normal[i]+fuzzy[i];
                if (pass >= 4) System.arraycopy(total, 0, steady, (pass-4)*samples, samples);
                for (long[] times : List.of(normal,fuzzy,total)) {
                    Arrays.sort(times);
                    System.out.printf(Locale.ROOT,"Timing %s pass %d %s median %.2f p95 %.2f max %.2f ms%n",
                        args[1],pass,times==normal?"normal":times==fuzzy?"fuzzy":"total",
                        times[times.length/2]/1e6,times[(int)Math.ceil(times.length*.95)-1]/1e6,times[times.length-1]/1e6);
                }
            }
            Arrays.sort(steady);
            System.out.printf(Locale.ROOT, "Steady %s n %d median %.3f p95 %.3f ms%n",
                    args[1], steady.length, (steady[steady.length/2-1]+steady[steady.length/2])/2e6,
                    steady[(int)Math.ceil(steady.length*.95)-1]/1e6);
        }
        try (var reopened = new DictionaryIndex(index, data)) {
            if (!args[1].equals("baseline")) {
                var prepare = DictionaryIndex.class.getDeclaredMethod("prepareShortIndex",
                        java.io.File.class, android.content.Context.class);
                prepare.invoke(reopened,index,context);
            }
            for (char ch = 'a'; ch <= 'z'; ch++) {
                for (int mask : new int[]{1, 2, 4, 7}) {
                    String input = Character.toString(ch);
                    var full = hits(DictionaryIndex.searchAll(input, Romanizer.Scheme.MOE1959,
                            (mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0, false,
                            FuzzyConfig.OFF, null, hanja, null, false, reopened));
                    snapshot.add("reopen/" + input + "/" + mask + "\t" + full);
                }
            }
        }
        Files.write(dir.resolve(args[1] + ".txt"), snapshot);
    }
}