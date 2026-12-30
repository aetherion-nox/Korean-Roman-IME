package io.github.aetherionnox.koreanroman.desktop;

import java.io.*;
import java.net.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.concurrent.*;
import javax.swing.SwingUtilities;

public final class Main {
    private static final int PROTOCOL = 1;
    private static final int QUERY = 1, MENU = 2, SETTINGS = 3, COMPOSE = 4, SHUTDOWN = 5,
            CONJUGATE = 6, OPEN_SETTINGS = 7, JAMO = 8, CANDIDATE_ACTIONS = 9, ACTIONS_GRID = 10, FORMS_GRID = 11,
            LOCALIZED_ACTIONS = 12, LOCALIZED_FORMS = 13;
    private Main() {}

    private static Settings settingsWindow;

    private static void openSettings(Engine engine) {
        Settings window = settingsWindow == null ? new Settings(engine) : settingsWindow;
        window.show();
        settingsWindow = window;
    }

    private static boolean showSettings(Engine engine) {
        var show = new FutureTask<>(() -> {
            openSettings(engine);
            return true;
        });
        SwingUtilities.invokeLater(show);
        try {
            return show.get(20, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException failure) {
            failure.printStackTrace(System.err);
        } finally {
            show.cancel(false);
        }
        return false;
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 2) throw new IllegalArgumentException("Expected data and asset directories");
        Path root = Path.of(args[0]), assets = Path.of(args[1]);
        Files.createDirectories(root);
        try (var lockFile = FileChannel.open(root.resolve("engine.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = lockFile.tryLock()) {
            if (lock == null) return;
            try (var log = new PrintStream(Files.newOutputStream(root.resolve("engine.log")),
                    true, StandardCharsets.UTF_8)) {
                var original = System.err;
                System.setErr(log);
                try { serve(root, assets); }
                catch (IOException | RuntimeException failure) {
                    failure.printStackTrace(log);
                    throw failure;
                } finally { System.setErr(original); }
            }
        }
    }

    private static void serve(Path root, Path assets) throws IOException {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String token = HexFormat.of().formatHex(key);
        var executor = new ThreadPoolExecutor(2, 2, 20, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32));
        try (var server = new ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))) {
            Engine engine = new Engine(root, assets);
            Path temporary = root.resolve("engine.endpoint.new");
            Files.writeString(temporary, server.getLocalPort() + " " + token + " 0.1.4 4\n", StandardCharsets.US_ASCII);
            Files.move(temporary, root.resolve("engine.endpoint"), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
            engine.warmInitials();
            while (!server.isClosed()) {
                Socket client = server.accept();
                try { executor.execute(() -> handle(client, token, engine, root)); }
                catch (RejectedExecutionException tooMany) { client.close(); }
            }
        } finally {
            executor.shutdownNow();
            Files.deleteIfExists(root.resolve("engine.endpoint"));
        }
    }

    // Reuse a serialized reply only when Engine returned the very same
    // immutable result. The display cache owns all settings/revision checks.
    // One direct-mapped slot per identity hash bucket, bounded in size.
    private record Encoded(Engine.Result result, byte[] bytes) {}
    private static final java.util.concurrent.atomic.AtomicReferenceArray<Encoded> packets =
            new java.util.concurrent.atomic.AtomicReferenceArray<>(512);

    private static byte[] packet(Engine.Result result) throws IOException {
        int slot = System.identityHashCode(result) & (packets.length() - 1);
        Encoded previous = packets.get(slot);
        if (previous != null && previous.result() == result) return previous.bytes();
        var bytes = new ByteArrayOutputStream(1024);
        var wire = new DataOutputStream(bytes);
        wire.writeInt(PROTOCOL);
        write(wire, result.composition());
        wire.writeInt(118);
        wire.writeInt(result.initializing() ? 1 : 0);
        wire.writeInt(result.options().size());
        for (var option : result.options()) {
            write(wire, option.label());
            write(wire, option.output());
        }
        byte[] response = bytes.toByteArray();
        if (!result.initializing() && response.length <= 8192)
            packets.set(slot, new Encoded(result, response));
        return response;
    }

    private static void handle(Socket client, String token, Engine engine, Path root) {
        try (client) {
            client.setSoTimeout(1500);
            client.setTcpNoDelay(true);
            var input = new DataInputStream(new BufferedInputStream(client.getInputStream()));
            var output = new DataOutputStream(new BufferedOutputStream(client.getOutputStream()));
            if (input.readInt() != PROTOCOL || !MessageDigest.isEqual(
                    read(input, 64).getBytes(StandardCharsets.US_ASCII), token.getBytes(StandardCharsets.US_ASCII))) return;
            int operation = input.readInt();
            boolean localized = operation == LOCALIZED_ACTIONS || operation == LOCALIZED_FORMS;
            boolean grid = operation == ACTIONS_GRID || operation == FORMS_GRID || localized;
            if (operation == SETTINGS || operation == OPEN_SETTINGS) {
                boolean opened = showSettings(engine);
                output.writeInt(PROTOCOL);
                if (operation == OPEN_SETTINGS) output.writeInt(opened ? 1 : 0);
            } else if (operation == SHUTDOWN) {
                output.writeInt(PROTOCOL);
                output.flush();
                try { Files.deleteIfExists(root.resolve("engine.endpoint")); }
                finally { System.exit(0); }
            } else if (operation == QUERY || operation == MENU || operation == COMPOSE || operation == CONJUGATE
                    || operation == JAMO || operation == CANDIDATE_ACTIONS || grid) {
                String raw = read(input, 640);
                int selection = input.readInt();
                String expected = read(input, 4096);
                if (raw.length() > 160) return;
                Engine.Result result = engine.query(raw, selection, operation == MENU || operation == CONJUGATE
                        || operation == CANDIDATE_ACTIONS || grid, expected, operation != COMPOSE && operation != JAMO,
                        operation == CONJUGATE || operation == FORMS_GRID || operation == LOCALIZED_FORMS, operation == JAMO,
                        operation == CANDIDATE_ACTIONS || operation == ACTIONS_GRID || operation == LOCALIZED_ACTIONS, grid);
                if (operation == QUERY || operation == COMPOSE) {
                    output.write(packet(result));
                    output.flush();
                    return;
                }
                output.writeInt(PROTOCOL);
                write(output, result.composition());
                output.writeInt(118); // Legacy field for a Windows host that still has the old DLL loaded.
                output.writeInt(result.initializing() ? 1 : 0);
                UiText language = localized ? UiText.selected(engine.settings) : UiText.SIMPLIFIED;
                if (grid) write(output, language.text(result.preferredStyle()));
                if (localized) {
                    write(output, language.text("←→ 语体   ↑↓ 形式   Enter 提交   Esc 返回"));
                    write(output, language.text("候选操作 · ↑↓ 选择   Enter 提交   Esc 返回"));
                    write(output, language.text("原型／词源"));
                }
                output.writeInt(result.options().size());
                for (Engine.Option option : result.options()) {
                    write(output, localized ? language.candidateLabel(option) : option.label());
                    write(output, option.output());
                    if (grid) write(output, language.text(option.style()));
                }
            }
            output.flush();
        } catch (IOException | RuntimeException error) {
            if (!(error instanceof EOFException)) System.err.println(error.getMessage());
        }
    }

    private static String read(DataInputStream input, int max) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > max) throw new IOException("Invalid message length");
        byte[] bytes = input.readNBytes(length);
        if (bytes.length != length) throw new EOFException();
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void write(DataOutputStream output, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(bytes.length);
        output.write(bytes);
    }
}
