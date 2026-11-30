package io.github.aetherionnox.koreanroman.dict;

import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import io.github.aetherionnox.koreanroman.core.Hangul;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/** Index a short prefix once per entry and keep its full spellings together for exact verification. */
final class PackedInflections implements AutoCloseable {
    private final SQLiteStatement forms;
    private final SQLiteStatement prefixes;
    private final Deflater deflater = new Deflater(Deflater.BEST_SPEED);

    PackedInflections(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE inflection_forms (entry INTEGER PRIMARY KEY, spellings BLOB NOT NULL)");
        db.execSQL("CREATE TABLE inflection_prefixes (prefix TEXT NOT NULL, entry INTEGER NOT NULL,"
                + " PRIMARY KEY(prefix,entry)) WITHOUT ROWID");
        forms = db.compileStatement("INSERT INTO inflection_forms VALUES (?,?)");
        prefixes = db.compileStatement("INSERT INTO inflection_prefixes VALUES (?,?)");
    }

    static String prefix(String key) {
        return key.substring(0, Math.min(key.length(), Hangul.isSyllable(key.charAt(0)) ? 3 : 6));
    }

    void add(long entry, Set<String> keys) {
        if (keys.isEmpty()) return;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        deflater.reset();
        prefixes.bindLong(2, entry);
        try (var writer = new OutputStreamWriter(new DeflaterOutputStream(bytes, deflater), StandardCharsets.UTF_8)) {
            String previous = "";
            for (String key : keys) {
                String prefix = prefix(key);
                if (!prefix.equals(previous)) {
                    prefixes.bindString(1, prefix);
                    prefixes.execute();
                    previous = prefix;
                }
                writer.write(key);
                writer.write('\n');
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Could not pack inflection spellings", failure);
        }
        forms.bindLong(1, entry);
        forms.bindBlob(2, bytes.toByteArray());
        forms.execute();
    }

    static boolean matches(byte[] spellings, String key) {
        try (var reader = new BufferedReader(new InputStreamReader(
                new InflaterInputStream(new ByteArrayInputStream(spellings)), StandardCharsets.UTF_8))) {
            String spelling;
            while ((spelling = reader.readLine()) != null) {
                int order = spelling.compareTo(key);
                if (order >= 0) return order == 0;
            }
            return false;
        } catch (IOException failure) {
            throw new IllegalStateException("Invalid packed inflection spellings", failure);
        }
    }

    @Override public void close() {
        deflater.end();
        try (prefixes; forms) {}
    }
}
