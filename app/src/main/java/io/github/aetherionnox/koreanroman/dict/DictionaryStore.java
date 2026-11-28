package io.github.aetherionnox.koreanroman.dict;

import android.content.Context;
import android.app.Application;
import android.net.Uri;
import android.os.CancellationSignal;
import android.system.ErrnoException;
import android.system.Os;
import android.util.AtomicFile;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

public final class DictionaryStore {
    public record State(String name, int count, String phase, int processed, String error, long revision, int percent, boolean basicOnly) {
        State(String name, int count, String phase, int processed, String error, long revision) {
            this(name, count, phase, processed, error, revision, phase.isEmpty() && count > 0 ? 100 : -1, false);
        }
    }
    public static final int PINYIN_BADGE = 1;
    public static final int LOAN_BADGE = 2;
    public static final int JAPANESE_BADGE = 4;
    private static final String BUILTIN = "builtin-hanja.zip";
    private JapaneseReadings japanese;
    public record ChannelMatch(String channel, int tier, int position) {}
    public record Hit(Candidate candidate, boolean exact, int badges, List<ChannelMatch> channels) {}
    public record Sense(String number, String definition) {}
    public record Detail(String record, String origin, String language, String nativeStatus,
                         String pos, String homonym, String target,
                         List<String> forms, List<Sense> senses) {}

    private static final Pattern GENERATION = Pattern.compile("dictionary-[a-f0-9-]{36}");
    private static DictionaryStore instance;

    public static synchronized DictionaryStore get(Context context) {
        if (instance == null) instance = new DictionaryStore((Application) context.getApplicationContext());
        return instance;
    }

    private final Application context;
    private final File root;
    private final AtomicFile pointer;
    private final AtomicFile pending;
    private final AtomicBoolean busy = new AtomicBoolean(true);
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final Object access = new Object();
    private final List<Runnable> searchObservers = new CopyOnWriteArrayList<>();
    private volatile State status = new State("", 0, "读取索引", 0, "", 0);
    private File version;
    private DictionaryIndex index;

    private DictionaryStore(Application context) {
        this(context, new File(context.getNoBackupFilesDir(), "dictionaries"));
    }

    DictionaryStore(Application context, File root) {
        this.context = context;
        this.root = root;
        pointer = new AtomicFile(new File(root, "active"));
        pending = new AtomicFile(new File(root, "pending"));
        writer.execute(() -> runJob(this::load));
    }

    public State state() { return status; }

    /** The observer is called on the writer thread when searchable data changes. */
    public void observeSearchable(Runnable observer) { searchObservers.add(observer); }

    public void stopObservingSearchable(Runnable observer) { searchObservers.remove(observer); }

    private void notifySearchable() {
        for (Runnable observer : searchObservers) observer.run();
    }


    /** Disk access. Invoke on a background thread. */
    public List<Hit> find(String raw, Romanizer.Scheme scheme, boolean korean, boolean pinyin, boolean loan,
                          boolean exactOnly, long revision) {
        return find(raw, scheme, korean, pinyin, loan, exactOnly, revision, null);
    }

    public List<Hit> find(String raw, Romanizer.Scheme scheme, boolean korean, boolean pinyin, boolean loan,
                          boolean exactOnly, long revision, CancellationSignal signal) {
        return find(raw, scheme, korean, pinyin, loan, exactOnly, revision, FuzzyConfig.OFF, signal);
    }

    public List<Hit> find(String raw, Romanizer.Scheme scheme, boolean korean, boolean pinyin, boolean loan,
                          boolean exactOnly, long revision, FuzzyConfig options, CancellationSignal signal) {
        return find(raw, scheme, korean, pinyin, loan, false, exactOnly, revision, options, signal);
    }

    public List<Hit> find(String raw, Romanizer.Scheme scheme, boolean korean, boolean pinyin, boolean loan,
                          boolean useJapanese, boolean exactOnly, long revision, FuzzyConfig options,
                          CancellationSignal signal) {
        synchronized (access) {
            if (index == null || status.revision != revision) return Collections.emptyList();
            return hits(index.search(raw, scheme, korean, pinyin, loan, exactOnly, options,
                    useJapanese ? japanese : null, signal));
        }
    }

    public List<Hit> findFuzzy(String raw, Romanizer.Scheme scheme, boolean roman, boolean pinyin, boolean loan,
                               long revision, FuzzyConfig options, List<Hit> normal, CancellationSignal signal) {
        return findFuzzy(raw, scheme, roman, pinyin, loan, false, revision, options, normal, signal);
    }

    public List<Hit> findFuzzy(String raw, Romanizer.Scheme scheme, boolean roman, boolean pinyin, boolean loan,
                               boolean useJapanese, long revision, FuzzyConfig options, List<Hit> normal,
                               CancellationSignal signal) {
        synchronized (access) {
            if (index == null || status.revision != revision) return Collections.emptyList();
            return hits(index.searchFuzzy(raw, scheme, roman, pinyin, loan, options, normal,
                    useJapanese ? japanese : null, signal));
        }
    }

    private static List<Hit> hits(List<DictionaryIndex.Match> matches) {
        List<Hit> results = new ArrayList<>();
        for (DictionaryIndex.Match match : matches) {
            List<ChannelMatch> channels = new ArrayList<>();
            match.channels().forEach((source, quality) ->
                    channels.add(new ChannelMatch(source.name(), quality.tier(), quality.position())));
            results.add(new Hit(match.candidate(), match.exact(), match.badges(),
                    Collections.unmodifiableList(channels)));
        }
        return results;
    }

    public Detail detail(long entry, long revision) {
        synchronized (access) {
            if (index == null || status.revision != revision || entry == 0) return null;
            return toDetail(index.detail(entry));
        }
    }

    public List<Detail> details(Candidate candidate, long revision) {
        synchronized (access) {
            if (index == null || status.revision != revision || candidate.entryId() == 0)
                return Collections.emptyList();
            List<Detail> details = new ArrayList<>();
            for (DictionaryIndex.Detail item : index.details(candidate)) details.add(toDetail(item));
            return details;
        }
    }

    private static Detail toDetail(DictionaryIndex.Detail detail) {
        if (detail == null) return null;
        List<Sense> senses = new ArrayList<>();
        for (DictionarySources.Sense sense : detail.meanings())
            senses.add(new Sense(sense.number(), sense.definition()));
        return new Detail(detail.source(), detail.rawOrigin(), detail.language(), detail.nativeStatus(),
                detail.pos(), detail.homonym(), detail.target(), detail.forms(), senses);
    }

    public boolean importFile(Uri uri, String name) {
        return submit(() -> install(name, uri, false));
    }

    public boolean hasBuiltin() {
        try {
            return java.util.Arrays.asList(context.getAssets().list("")).contains(BUILTIN);
        } catch (IOException unavailable) {
            return false;
        }
    }

    public boolean restoreBuiltin() {
        return hasBuiltin() && submit(() -> install("hanja_dict.db", null, false));
    }

    public boolean rebuild() {
        return submit(() -> {
            if (version == null) throw new IOException("暂无可重新索引的词典");
            if (index != null && index.spellingPending() && status.basicOnly()) {
                finishSpelling(new File(version, "index.db"), status.name(), status.count());
            } else {
                install(status.name.isEmpty() ? "已导入词典" : status.name, null, true);
            }
        });
    }

    public boolean remove() {
        return submit(() -> {
            synchronized (access) {
                setPointer("");
                pending.delete();
                if (index != null) index.close();
                index = null;
                version = null;
                status = new State("", 0, "", 0, "", status.revision + 1);
            }
            notifySearchable();
            clearPrevious(null);
        });
    }

    private interface Job { void run() throws IOException; }

    private boolean submit(Job job) {
        if (!busy.compareAndSet(false, true)) return false;
        writer.execute(() -> runJob(job));
        return true;
    }

    private void runJob(Job job) {
        try {
            ensureRoot();
            job.run();
        } catch (IOException | RuntimeException e) {
            State previous = status;
            String summary = e.getLocalizedMessage();
            if (summary == null || summary.trim().isEmpty()) summary = e.getClass().getSimpleName();
            if (summary.length() > 360) summary = summary.substring(0, 360);
            status = new State(previous.name, previous.count, "", 0, summary, previous.revision,
                    previous.basicOnly ? -1 : previous.percent, previous.basicOnly);
        } finally {
            busy.set(false);
        }
    }

    private void load() throws IOException {
        try {
            japanese = JapaneseReadings.prepare(context, root);
        } catch (IOException unavailable) {
            android.util.Log.w("RomanIME", "Could not prepare Japanese reading index", unavailable);
        }
        File active = readPointer(pointer);
        File target = readPointer(pending);
        DictionaryIndex.Info info = null;
        if (active != null) {
            DictionaryIndex loaded = new DictionaryIndex(new File(active, "index.db"));
            try {
                info = loaded.info();
            } catch (RuntimeException e) {
                loaded.close();
                throw e;
            }
            boolean incomplete = loaded.spellingPending();
            synchronized (access) {
                index = loaded;
                version = active;
                status = new State(info.name(), info.words(), incomplete ? "准备模糊索引" : "",
                        0, "", status.revision + 1, incomplete ? -1 : 100, incomplete);
            }
            notifySearchable();
        } else {
            status = new State("", 0, target == null ? "" : "恢复词典导入", 0, "", status.revision + 1);
        }
        if (target != null && !target.equals(active)) {
            String name;
            try (DictionaryIndex partial = new DictionaryIndex(new File(target, "index.db"))) {
                name = partial.info().name();
            }
            finishInstall(target, name);
            return;
        }
        pending.delete();
        clearPrevious(active);
        if (active == null && !pointer.getBaseFile().isFile() && hasBuiltin()) {
            install("hanja_dict.db", null, false);
            return;
        }
        if (info != null && index.spellingPending()) {
            finishSpelling(new File(active, "index.db"), info.name(), info.words());
        }
    }

    private File readPointer(AtomicFile file) throws IOException {
        String name;
        try {
            name = new String(file.readFully(), StandardCharsets.UTF_8);
        } catch (FileNotFoundException missing) {
            return null;
        }
        if (name.isEmpty()) return null;
        if (!GENERATION.matcher(name).matches()) throw new IOException("词典状态损坏，请重新导入");
        return new File(root, name);
    }

    private void install(String name, Uri input, boolean fromExisting) throws IOException {
        File target = new File(root, "dictionary-" + UUID.randomUUID());
        if (!target.mkdir()) throw new IOException("无法创建词典目录");
        boolean prepared = false;
        try {
            File original = new File(target, "source");
            stage("复制词典", 0, -1);
            if (fromExisting) {
                File existing = new File(version, "source");
                try {
                    Os.link(existing.getPath(), original.getPath());
                } catch (ErrnoException unsupported) {
                    try (InputStream contents = new FileInputStream(existing)) { copy(contents, original); }
                }
            } else if (input == null) {
                try (var archive = new java.util.zip.ZipInputStream(context.getAssets().open(BUILTIN))) {
                    var member = archive.getNextEntry();
                    if (member == null || !member.getName().equals("hanja_dict.db"))
                        throw new IOException("内置词典格式错误");
                    copy(archive, original);
                }
            } else {
                try (InputStream contents = context.getContentResolver().openInputStream(input)) {
                    if (contents == null) throw new IOException("系统文件选择器无法打开词典");
                    copy(contents, original);
                }
            }
            boolean zip = isZip(original);
            stage(zip ? "读取官方 JSON" : "检查 SQLite", 0, -1);
            DictionaryIndex.prepareBase(new File(target, "index.db"), name, index == null);
            setPointer(pending, target.getName());
            prepared = true;
        } finally {
            if (!prepared) clear(target);
        }
        finishInstall(target, name);
    }

    private void finishInstall(File target, String name) throws IOException {
        boolean activated = false;
        try {
            File original = new File(target, "source");
            File database = new File(target, "index.db");
            int count = DictionaryIndex.build(database, original, isZip(original), name, new Pinyin(context),
                    this::stage, index == null ? rows -> preview(database, name, rows) : null);
            DictionaryIndex built = new DictionaryIndex(database);
            try {
                setPointer(target.getName());
                synchronized (access) {
                    if (index != null) index.close();
                    index = built;
                    version = target;
                    status = new State(name, count, "准备模糊索引", 0, "", status.revision + 1, -1, true);
                    activated = true;
                }
            } finally {
                if (!activated) built.close();
            }
            pending.delete();
            notifySearchable();
            clearPrevious(target);
            finishSpelling(database, name, count);
        } finally {
            if (!activated) {
                boolean discardedPreview = false;
                synchronized (access) {
                    if (index != null && version == null) {
                        index.close();
                        index = null;
                        status = new State("", 0, "", 0, "", status.revision + 1);
                        discardedPreview = true;
                    }
                }
                pending.delete();
                if (discardedPreview) notifySearchable();
                clear(target);
            }
        }
    }

    private void preview(File database, String name, int rows) {
        synchronized (access) {
            State previous = status;
            boolean first = index == null;
            if (first) index = new DictionaryIndex(database);
            status = new State(name, rows, previous.phase, rows, "", previous.revision + (first ? 1 : 0),
                    previous.percent, true);
        }
        notifySearchable();
    }

    private void finishSpelling(File database, String name, int count) {
        DictionaryIndex.buildSpelling(database, this::stage);
        DictionaryIndex ready = new DictionaryIndex(database);
        synchronized (access) {
            index.close();
            index = ready;
            status = new State(name, count, "", 0, "", status.revision + 1);
        }
        notifySearchable();
    }

    private void stage(String phase, int processed, int percent) {
        State previous = status;
        status = new State(previous.name, previous.count, phase, processed, "", previous.revision, percent,
                previous.basicOnly);
    }

    private void ensureRoot() throws IOException {
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("无法建立词典目录");
    }

    private void setPointer(String name) throws IOException {
        setPointer(pointer, name);
    }

    private static void setPointer(AtomicFile pointer, String name) throws IOException {
        FileOutputStream handle = pointer.startWrite();
        try {
            handle.write(name.getBytes(StandardCharsets.UTF_8));
            pointer.finishWrite(handle);
        } catch (IOException | RuntimeException err) {
            pointer.failWrite(handle);
            throw err;
        }
    }

    private void clearPrevious(File retain) {
        File[] folders = root.listFiles();
        if (folders == null) return;
        for (File folder : folders)
            if (!folder.equals(retain) && GENERATION.matcher(folder.getName()).matches()) clear(folder);
    }

    private static void clear(File directory) {
        File[] children = directory.listFiles();
        if (children != null) for (File file : children) file.delete();
        directory.delete();
    }

    private static void copy(InputStream in, File to) throws IOException {
        try (FileOutputStream out = new FileOutputStream(to)) {
            byte[] buffer = new byte[128 * 1024];
            int length;
            while ((length = in.read(buffer)) != -1) out.write(buffer, 0, length);
            out.getFD().sync();
        }
    }

    private static boolean isZip(File file) throws IOException {
        byte[] header = new byte[16];
        int count;
        try (FileInputStream in = new FileInputStream(file)) { count = in.read(header); }
        if (count == header.length && new String(header, StandardCharsets.US_ASCII).equals("SQLite format 3\0"))
            return false;
        if (count >= 4 && header[0] == 'P' && header[1] == 'K' && header[2] == 3 && header[3] == 4)
            return true;
        throw new IOException("请选择官方 JSON ZIP 或解压后的 hanja_dict.db");
    }
}
