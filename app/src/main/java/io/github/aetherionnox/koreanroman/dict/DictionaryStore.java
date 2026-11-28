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
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final Object access = new Object();
    private final List<Runnable> searchObservers = new CopyOnWriteArrayList<>();
    private volatile State status = new State("", 0, "读取索引", 0, "", 0);
    private File version;
    private DictionaryIndex index;

    private DictionaryStore(Application context) {
        this.context = context;
        root = new File(context.getNoBackupFilesDir(), "dictionaries");
        pointer = new AtomicFile(new File(root, "active"));
        writer.execute(this::load);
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
        synchronized (access) {
            if (index == null || status.revision != revision) return Collections.emptyList();
            return hits(index.search(raw, scheme, korean, pinyin, loan, exactOnly, options, signal));
        }
    }

    public List<Hit> findFuzzy(String raw, Romanizer.Scheme scheme, boolean roman, boolean pinyin, boolean loan,
                               long revision, FuzzyConfig options, List<Hit> normal, CancellationSignal signal) {
        synchronized (access) {
            if (index == null || status.revision != revision) return Collections.emptyList();
            return hits(index.searchFuzzy(raw, scheme, roman, pinyin, loan, options, normal, signal));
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

    private void load() {
        try {
            ensureRoot();
            String active;
            try {
                active = new String(pointer.readFully(), StandardCharsets.UTF_8);
            } catch (FileNotFoundException missing) {
                active = "";
            }
            if (active.isEmpty()) {
                status = new State("", 0, "", 0, "", status.revision + 1);
                clearPrevious(null);
                return;
            }
            if (!GENERATION.matcher(active).matches()) throw new IOException("词典状态损坏，请重新导入");
            File folder = new File(root, active);
            DictionaryIndex loaded = new DictionaryIndex(new File(folder, "index.db"));
            try {
                DictionaryIndex.Info info = loaded.info();
                synchronized (access) {
                    index = loaded;
                    version = folder;
                    status = new State(info.name(), info.words(), "", 0, "", status.revision + 1,
                            loaded.spellingPending() ? -1 : 100, loaded.spellingPending());
                }
                notifySearchable();
                clearPrevious(version);
                if (loaded.spellingPending() && busy.compareAndSet(false, true)) {
                    File database = new File(version, "index.db");
                    runJob(() -> finishSpelling(database, info.name(), info.words()));
                }
            } catch (RuntimeException e) {
                loaded.close();
                throw e;
            }
        } catch (IOException | RuntimeException e) {
            status = new State("", 0, "", 0, "读取词典失败 · " + e.getLocalizedMessage(), status.revision + 1);
        }
    }

    private void install(String name, Uri input, boolean fromExisting) throws IOException {
        File target = new File(root, "dictionary-" + UUID.randomUUID());
        if (!target.mkdir()) throw new IOException("无法创建词典目录");
        boolean activated = false;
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
            } else {
                try (InputStream contents = context.getContentResolver().openInputStream(input)) {
                    if (contents == null) throw new IOException("系统文件选择器无法打开词典");
                    copy(contents, original);
                }
            }
            boolean zip = isZip(original);
            stage(zip ? "读取官方 JSON" : "检查 SQLite", 0, -1);
            File database = new File(target, "index.db");
            int count = DictionaryIndex.build(database, original, zip, name, new Pinyin(context),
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
