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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

public final class DictionaryStore implements AutoCloseable {
    public record State(String name, int count, String phase, int processed, String error, long revision, int percent, boolean basicOnly) {
        State(String name, int count, String phase, int processed, String error, long revision) {
            this(name, count, phase, processed, error, revision, phase.isEmpty() && count > 0 ? 100 : -1, false);
        }
    }
    public static final int PINYIN_BADGE = 1;
    public static final int LOAN_BADGE = 2;
    public static final int JAPANESE_BADGE = 4;
    private static final String BUILTIN = "builtin-hanja.zip";
    private volatile JapaneseReadings japanese;
    private volatile SingleHanja singleHanja;
    private Pinyin pinyinReadings;
    public record ChannelMatch(String channel, int tier, int position) {}
    public record Hit(Candidate candidate, boolean exact, int badges, List<ChannelMatch> channels) {}
    public record Sense(String number, String definition) {}
    public record Detail(String record, String origin, String language, String nativeStatus,
                         String pos, String homonym, String target,
                         List<String> forms, List<Sense> senses) {}

    private static final Pattern GENERATION = Pattern.compile("dictionary-[a-f0-9-]{36}");
    private static DictionaryStore instance;

    public static DictionaryStore get(Context context) {
        return get(context, false);
    }

    public static DictionaryStore getForAndroidIme(Context context) {
        return get(context, true);
    }

    private static synchronized DictionaryStore get(Context context, boolean prepareRomanPreview) {
        if (instance == null) {
            var app = (Application) context.getApplicationContext();
            instance = new DictionaryStore(app, new File(app.getNoBackupFilesDir(), "dictionaries"),
                    prepareRomanPreview);
        }
        return instance;
    }

    private final Application context;
    private final File root;
    private final boolean prepareRomanPreview;
    private final AtomicFile pointer;
    private final AtomicFile pending;
    private final AtomicBoolean busy = new AtomicBoolean(true);
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final Object access = new Object();
    private final List<Runnable> searchObservers = new CopyOnWriteArrayList<>();
    private volatile State status = new State("", 0, "读取索引", 0, "", 0);
    private volatile File version;
    private DictionaryIndex index;
    private record RomanPreview(long revision, Map<String, List<Hit>> keys) {}
    private volatile RomanPreview shortRomanPreview = new RomanPreview(-1, Map.of());
    private volatile CustomDictionary custom;
    private volatile long customRevision;
    private final Object customStartup = new Object();

    public record CustomEntry(long id, String prototype, String origin, String definition, String partOfSpeech) {}
    public record CustomResult(boolean saved, String error, String warning) {}
    public record Storage(long source, long index, long wal, long other) {
        public boolean empty() { return source == 0 && index == 0 && wal == 0 && other == 0; }

        public String[] formatted() {
            return new String[]{size(source), size(index), size(wal), size(other)};
        }

        private static String size(long bytes) {
            if (bytes >= 1L << 30)
                return String.format(java.util.Locale.ROOT, "%.2f GiB", bytes / (double) (1L << 30));
            return String.format(java.util.Locale.ROOT, "%.1f MiB", bytes / (double) (1L << 20));
        }
    }

    public Storage storage() {
        File active = version;
        long other = 0;
        File[] folders = root.listFiles();
        if (folders != null) for (File folder : folders) {
            if (folder.equals(active) || !GENERATION.matcher(folder.getName()).matches()) continue;
            File[] files = folder.listFiles();
            if (files != null) for (File file : files) if (file.isFile()) other += file.length();
        }
        if (active == null) return new Storage(0, 0, 0, other);
        long source = new File(active, "source").length() + DictionarySourceArchive.expanded(active).length()
                + new File(active, "source.gz.part").length();
        return new Storage(source, new File(active, "index.db").length(),
                new File(active, "index.db-wal").length(), other);
    }

    public record ImportIssue(int row, String message, boolean warning) {}
    public record CustomImport(int added, int duplicates, List<ImportIssue> issues) {}

    DictionaryStore(Application context, File root) {
        this(context, root, false);
    }

    private DictionaryStore(Application context, File root, boolean prepareRomanPreview) {
        this.context = context;
        this.prepareRomanPreview = prepareRomanPreview;
        this.root = root;
        pointer = new AtomicFile(new File(root, "active"));
        pending = new AtomicFile(new File(root, "pending"));
        writer.execute(() -> runJob(this::load));
    }

    public boolean isBusy() { return busy.get(); }

    public State state() {
        State snapshot = status;
        long revision = customRevision;
        return revision == 0 ? snapshot : new State(snapshot.name, snapshot.count, snapshot.phase,
                snapshot.processed, snapshot.error, snapshot.revision + revision, snapshot.percent, snapshot.basicOnly);
    }

    public boolean hasSearchableWords() {
        CustomDictionary personal = custom;
        return status.count > 0 || (personal != null && personal.count > 0);
    }

    private DictionaryIndex personalIndex() {
        CustomDictionary personal = custom;
        return personal == null || personal.count == 0 ? null : personal.index;
    }

    private CustomDictionary customDictionary() throws IOException {
        CustomDictionary loaded;
        boolean opened = false;
        synchronized (customStartup) {
            loaded = custom;
            if (loaded == null) {
                ensureRoot();
                loaded = new CustomDictionary(context, new File(root, "personal.db"));
                synchronized (access) {
                    custom = loaded;
                    if (loaded.count > 0) customRevision++;
                }
                opened = loaded.count > 0;
            }
        }
        if (opened) notifySearchable();
        return loaded;
    }

    /** Personal dictionary APIs perform disk I/O and are called from background threads. */
    public List<CustomEntry> listCustom(String search, int offset, int limit) throws IOException {
        return customDictionary().list(search.trim(), Math.max(0, offset), Math.max(1, Math.min(200, limit)));
    }

    public CustomResult saveCustom(long id, String prototype, String origin, String definition,
                                   boolean allowWarning) throws IOException {
        return saveCustom(id, prototype, origin, definition, "", allowWarning);
    }

    public CustomResult saveCustom(long id, String prototype, String origin, String definition,
                                   String partOfSpeech, boolean allowWarning) throws IOException {
        CustomResult result = customDictionary().save(id, prototype, origin, definition, partOfSpeech, allowWarning,
                this::inferCustomPos);
        if (result.saved()) customChanged();
        return result;
    }

    public boolean deleteCustom(long id) throws IOException {
        boolean deleted = customDictionary().delete(id);
        if (deleted) customChanged();
        return deleted;
    }

    private void customChanged() {
        synchronized (access) { customRevision++; }
        notifySearchable();
    }

    private String inferCustomPos(String word) {
        synchronized (access) {
            String pos = index == null ? "" : index.unambiguousPos(word);
            if (!pos.isEmpty()) return pos;
        }
        return CustomDictionary.conservativePos(word);
    }

    public void exportCustom(java.io.OutputStream stream) throws IOException, org.json.JSONException {
        stream.write(customDictionary().exportJson().toString(2).getBytes(StandardCharsets.UTF_8));
    }

    public CustomImport importCustom(InputStream stream, boolean allowWarnings)
            throws IOException, org.json.JSONException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int size;
        while ((size = stream.read(buffer)) != -1) {
            if (bytes.size() + size > 16 * 1024 * 1024) throw new IOException("JSON 文件超过大小限制");
            bytes.write(buffer, 0, size);
        }
        org.json.JSONObject file = new org.json.JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        if (file.optInt("version", -1) != 1) throw new IOException("不支持的自建词典 JSON 格式");
        org.json.JSONArray rows = file.getJSONArray("entries");
        List<ImportIssue> issues = new ArrayList<>();
        int added = 0, duplicates = 0;
        CustomDictionary personal = customDictionary();
        try {
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject row = rows.optJSONObject(i);
                if (row != null && row.has("part_of_speech") && !(row.opt("part_of_speech") instanceof String)) {
                    issues.add(new ImportIssue(i + 1, "词性须为 80 字以内的文本", false));
                    continue;
                }
                if (row == null || !(row.opt("prototype") instanceof String)
                        || !(row.opt("origin") instanceof String)
                        || (!row.isNull("definition") && !(row.opt("definition") instanceof String))) {
                    issues.add(new ImportIssue(i + 1, "JSON 词条需要字符串字段原型和词源", false));
                    continue;
                }
                CustomResult result = personal.save(0, row.optString("prototype"), row.optString("origin"),
                        row.isNull("definition") ? "" : row.optString("definition"),
                        row.optString("part_of_speech", ""), allowWarnings, this::inferCustomPos);
                if (result.saved()) added++;
                else if (result.error().equals("相同的词条已存在")) duplicates++;
                else issues.add(new ImportIssue(i + 1, result.warning().isEmpty()
                        ? result.error() : result.warning(), !result.warning().isEmpty()));
            }
        } finally {
            if (added > 0) customChanged();
        }
        return new CustomImport(added, duplicates, Collections.unmodifiableList(issues));
    }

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

    /** Immutable, in-memory exact single-Hanja candidates; never waits for the main index lock. */
    public List<Hit> findFastHanja(String raw, boolean pinyin) {
        SingleHanja table = singleHanja;
        if (!pinyin || table == null || raw.isEmpty()) return Collections.emptyList();
        return hits(DictionaryIndex.singleHanjaMatches(table, Pinyin.key(raw), Collections.emptyMap()));
    }

    /** Exact Japanese reading lookup uses the small read-only reading table, not the main database. */
    public List<Hit> findFastHanja(String raw, boolean pinyin, boolean useJapanese,
                                   FuzzyConfig options, CancellationSignal signal) {
        SingleHanja table = singleHanja;
        if (table == null || raw.isEmpty()) return Collections.emptyList();
        JapaneseReadings jp = japanese;
        Map<String, Integer> readings = useJapanese && jp != null
                ? jp.find(raw, false, true, options, signal) : Collections.emptyMap();
        return hits(DictionaryIndex.singleHanjaMatches(table, pinyin ? Pinyin.key(raw) : "", readings));
    }

    public List<Hit> previewRomanExact(String raw, long revision) {
        State current = status;
        RomanPreview preview = shortRomanPreview;
        if (raw.length() > 3 || current.basicOnly()
                || current.revision() != preview.revision() || current.revision() + customRevision != revision)
            return List.of();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z')) return List.of();
        }
        return preview.keys().getOrDefault(raw.toLowerCase(java.util.Locale.ROOT), List.of());
    }

    private Map<String, List<Hit>> prepareShortRomanPreview(DictionaryIndex dictionary) {
        if (!prepareRomanPreview) return Map.of();
        try {
            Map<String, List<Hit>> data = new java.util.HashMap<>();
            dictionary.prepareShortRomanPreview().forEach((key, rows) -> data.put(key, List.copyOf(hits(rows))));
            return Map.copyOf(data);
        } catch (RuntimeException unavailable) {
            android.util.Log.w("RomanIME", "Short Roman preview unavailable; using the normal index", unavailable);
            return Map.of();
        }
    }

    public boolean hasFastHanja() { return singleHanja != null; }

    public List<Hit> find(String raw, Romanizer.Scheme scheme, boolean korean, boolean pinyin, boolean loan,
                          boolean useJapanese, boolean exactOnly, long revision, FuzzyConfig options,
                          CancellationSignal signal) {
        return find(raw, scheme, korean, pinyin, loan, useJapanese, exactOnly, revision, options, signal, false);
    }

    public List<Hit> find(String raw, Romanizer.Scheme scheme, boolean korean, boolean pinyin, boolean loan,
                          boolean useJapanese, boolean exactOnly, long revision, FuzzyConfig options,
                          CancellationSignal signal, boolean directCodas) {
        synchronized (access) {
            DictionaryIndex personal = personalIndex();
            if (status.revision + customRevision != revision) return Collections.emptyList();
            if (index == null && personal == null) return findFastHanja(raw, pinyin, useJapanese, options, signal);
            return hits(DictionaryIndex.searchAll(raw, scheme, korean, pinyin, loan, exactOnly, options,
                    useJapanese ? japanese : null, singleHanja, signal, directCodas, index, personal));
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
            DictionaryIndex personal = personalIndex();
            if ((index == null && personal == null) || status.revision + customRevision != revision)
                return Collections.emptyList();
            return hits(DictionaryIndex.searchFuzzyAll(raw, scheme, roman, pinyin, loan, options, normal,
                    useJapanese ? japanese : null, signal, index, personal));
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
            DictionaryIndex owner = entry < 0 ? personalIndex() : index;
            if (owner == null || status.revision + customRevision != revision || entry == 0) return null;
            return toDetail(owner.detail(entry));
        }
    }

    public List<Detail> details(Candidate candidate, long revision) {
        synchronized (access) {
            if (status.revision + customRevision != revision || candidate.entryId() == 0)
                return Collections.emptyList();
            List<Detail> details = new ArrayList<>();
            DictionaryIndex personal = personalIndex();
            if (personal != null) {
                for (DictionaryIndex.Detail item : personal.details(candidate, candidate.entryId() < 0))
                    details.add(toDetail(item));
            }
            if (index != null) {
                for (DictionaryIndex.Detail item : index.details(candidate, candidate.entryId() > 0))
                    details.add(toDetail(item));
            }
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
                compactSource(version);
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
        // Keep optional acceleration off the startup and import critical paths.
        // The single writer owns the active index until this job returns.
        if (index != null && version != null && !status.basicOnly() && status.error().isEmpty()) {
            try {
                index.prepareShortIndex(new File(version, "index.db"), context);
            } catch (IOException | RuntimeException unavailable) {
                android.util.Log.w("RomanIME", "Using full prefix lookup", unavailable);
            }
        }
    }

    static String bundledRevision(Context context, String asset) throws IOException {
        var metadata = new java.util.Properties();
        try (InputStream input = context.getAssets().open("dictionary-release.version")) {
            metadata.load(input);
        } catch (FileNotFoundException absent) {
            return "";
        }
        String value = metadata.getProperty(asset, "");
        return value.matches("[0-9a-f]{64}") ? value : "";
    }

    private void load() throws IOException {
        try {
            singleHanja = new SingleHanja(context);
        } catch (IOException unavailable) {
            android.util.Log.w("RomanIME", "Could not prepare standalone Hanja readings", unavailable);
        }
        try {
            japanese = JapaneseReadings.prepare(context, root);
        } catch (IOException unavailable) {
            android.util.Log.w("RomanIME", "Could not prepare Japanese reading index", unavailable);
        }
        try {
            customDictionary();
        } catch (IOException | RuntimeException unavailable) {
            android.util.Log.w("RomanIME", "Could not open personal dictionary", unavailable);
        }
        File active = readPointer(pointer);
        File target = readPointer(pending);
        DictionaryIndex.Info info = null;
        if (active != null) {
            File marker = new File(active, "bundled-version");
            String bundled = bundledRevision(context, "hanja");
            if (target == null && marker.isFile() && !bundled.isEmpty()) {
                try (InputStream saved = new FileInputStream(marker)) {
                    byte[] value = new byte[64];
                    int length = saved.read(value);
                    if (length != value.length || !bundled.equals(new String(value, StandardCharsets.US_ASCII))) {
                        install("hanja_dict.db", null, false);
                        return;
                    }
                }
            }
            File indexFile = new File(active, "index.db");
            if (!DictionaryIndex.compatible(indexFile)) {
                version = active;
                install("已导入词典", null, true);
                return;
            }
            DictionaryIndex.reclaimWal(indexFile);
            DictionaryIndex loaded = new DictionaryIndex(indexFile, pinyinReadings());
            try {
                info = loaded.info();
            } catch (RuntimeException e) {
                loaded.close();
                throw e;
            }
            boolean incomplete = loaded.spellingPending() || loaded.inflectionsPending();
            Map<String, List<Hit>> preview = incomplete ? Map.of() : prepareShortRomanPreview(loaded);
            synchronized (access) {
                index = loaded;
                version = active;
                status = new State(info.name(), info.words(), incomplete ? "检查索引进度" : "",
                        0, "", status.revision + 1, incomplete ? -1 : 100, incomplete);
                shortRomanPreview = new RomanPreview(status.revision(), preview);
            }
            notifySearchable();
        } else {
            synchronized (access) {
                status = new State("", 0, target == null ? "" : "恢复词典导入", 0, "", status.revision + 1);
            }
            if (personalIndex() != null) notifySearchable();
        }
        if (target != null && !target.equals(active)) {
            File targetIndex = new File(target, "index.db");
            if (!DictionaryIndex.compatible(targetIndex)) {
                version = target;
                install("已导入词典", null, true);
                return;
            }
            String name;
            try (DictionaryIndex partial = new DictionaryIndex(targetIndex)) {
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
        if (info != null && (index.spellingPending() || index.inflectionsPending())) {
            finishSpelling(new File(active, "index.db"), info.name(), info.words());
        }
        if (active != null) compactSource(active);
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
            if (fromExisting) {
                File marker = new File(version, "bundled-version");
                if (marker.isFile()) {
                    try (InputStream stamp = new FileInputStream(marker)) { copy(stamp, new File(target, "bundled-version")); }
                }
            } else if (input == null) {
                String bundled = bundledRevision(context, "hanja");
                if (!bundled.isEmpty()) {
                    try (var stamp = new java.io.ByteArrayInputStream(bundled.getBytes(StandardCharsets.US_ASCII))) {
                        copy(stamp, new File(target, "bundled-version"));
                    }
                }
            }
            if (!fromExisting) DictionarySourceArchive.isZip(original);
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
            File original = DictionarySourceArchive.openForBuild(target, this::stage);
            File database = new File(target, "index.db");
            boolean zip = DictionarySourceArchive.isZip(original);
            stage(zip ? "读取官方 JSON" : "检查 SQLite", 0, -1);
            int count = DictionaryIndex.build(database, original, zip, name, new Pinyin(context),
                    this::stage, index == null ? rows -> preview(database, name, rows) : null);
            DictionaryIndex built = new DictionaryIndex(database, pinyinReadings());
            try {
                setPointer(target.getName());
                synchronized (access) {
                    if (index != null) index.close();
                    index = built;
                    version = target;
                    status = new State(name, count, "检查索引进度", 0, "", status.revision + 1, -1, true);
                    activated = true;
                }
            } finally {
                if (!activated) built.close();
            }
            pending.delete();
            notifySearchable();
            DictionarySourceArchive.expanded(target).delete();
            clearPrevious(target);
            finishSpelling(database, name, count);
            compactSource(target);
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
            if (first) index = new DictionaryIndex(database, pinyinReadings());
            status = new State(name, rows, previous.phase, rows, "", previous.revision + (first ? 1 : 0),
                    previous.percent, true);
        }
        notifySearchable();
    }

    private Pinyin pinyinReadings() {
        if (pinyinReadings == null) {
            try {
                pinyinReadings = new Pinyin(context);
            } catch (IOException unavailable) {
                android.util.Log.w("RomanIME", "Could not load dictionary pinyin readings", unavailable);
            }
        }
        return pinyinReadings;
    }

    private void finishSpelling(File database, String name, int count) throws IOException {
        DictionaryIndex.buildSpelling(database, new Pinyin(context), this::stage);
        DictionaryIndex.buildInflections(database, this::stage);
        stage("正在启用新索引", 0, -1);
        DictionaryIndex.reclaimWal(database);
        DictionaryIndex ready = new DictionaryIndex(database, pinyinReadings());
        Map<String, List<Hit>> preview = prepareShortRomanPreview(ready);
        synchronized (access) {
            index.close();
            index = ready;
            status = new State(name, count, "", 0, "", status.revision + 1);
            shortRomanPreview = new RomanPreview(status.revision(), preview);
        }
        notifySearchable();
    }

    private void stage(String phase, int processed, int percent) {
        State previous = status;
        status = new State(previous.name, previous.count, phase, processed, "", previous.revision, percent,
                previous.basicOnly);
    }

    private void compactSource(File active) {
        DictionarySourceArchive.expanded(active).delete();
        State ready = status;
        try {
            DictionarySourceArchive.compact(active, this::stage);
        } finally {
            status = ready;
        }
    }

    @Override public void close() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS))
                throw new IllegalStateException("Dictionary writer is still active");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
        synchronized (access) {
            if (index != null) index.close();
            if (custom != null) custom.close();
            index = null;
            custom = null;
        }
        synchronized (DictionaryStore.class) {
            if (instance == this) instance = null;
        }
    }

    private void ensureRoot() throws IOException {
        if (!root.isDirectory() && !root.mkdirs() && !root.isDirectory()) throw new IOException("无法建立词典目录");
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
        if (!directory.delete() && directory.exists())
            android.util.Log.w("RomanIME", "Could not clean up dictionary directory: " + directory.getName(), null);
    }

    private static void copy(InputStream in, File to) throws IOException {
        try (FileOutputStream out = new FileOutputStream(to)) {
            byte[] buffer = new byte[128 * 1024];
            int length;
            while ((length = in.read(buffer)) != -1) out.write(buffer, 0, length);
            out.getFD().sync();
        }
    }

}
