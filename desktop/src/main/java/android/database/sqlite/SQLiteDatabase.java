package android.database.sqlite;

import android.database.Cursor;
import android.database.DatabaseUtils;
import android.os.CancellationSignal;
import java.nio.file.*;
import java.sql.*;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;

public final class SQLiteDatabase implements AutoCloseable {
    public static final int OPEN_READWRITE = 0, OPEN_READONLY = 1, CREATE_IF_NECESSARY = 2,
            ENABLE_WRITE_AHEAD_LOGGING = 4, NO_LOCALIZED_COLLATORS = 8;
    private final Connection connection;
    private boolean successful;
    private SQLiteDatabase(Connection connection) { this.connection = connection; }

    public static SQLiteDatabase openDatabase(String path, Object ignored, int flags) {
        if ((flags & CREATE_IF_NECESSARY) == 0 && !Files.isRegularFile(Path.of(path)))
            throw new IllegalStateException("Missing SQLite file: " + path);
        SQLiteConfig settings = new SQLiteConfig();
        settings.setBusyTimeout(5000);
        settings.setReadOnly((flags & OPEN_READONLY) != 0);
        if ((flags & CREATE_IF_NECESSARY) == 0) settings.resetOpenMode(SQLiteOpenMode.CREATE);
        if ((flags & ENABLE_WRITE_AHEAD_LOGGING) != 0)
            settings.setJournalMode(SQLiteConfig.JournalMode.WAL);
        try { return new SQLiteDatabase(settings.createConnection("jdbc:sqlite:" + path)); }
        catch (SQLException error) { throw new IllegalStateException(error); }
    }

    public Cursor rawQuery(String sql, String[] arguments) { return rawQuery(sql, arguments, null); }
    public Cursor rawQuery(String sql, String[] arguments, CancellationSignal signal) {
        if (signal != null) signal.throwIfCanceled();
        PreparedStatement statement = prepare(sql);
        try {
            if (arguments != null)
                for (int i = 0; i < arguments.length; i++) statement.setString(i + 1, arguments[i]);
            return new Cursor(statement, statement.executeQuery(), signal);
        } catch (SQLException error) {
            try { statement.close(); } catch (SQLException close) { error.addSuppressed(close); }
            throw new IllegalStateException(error);
        }
    }
    PreparedStatement prepare(String sql) {
        try { return connection.prepareStatement(sql); }
        catch (SQLException error) { throw new IllegalStateException(error); }
    }
    public SQLiteStatement compileStatement(String sql) { return new SQLiteStatement(this, prepare(sql)); }
    public void execSQL(String sql) { execSQL(sql, new Object[0]); }
    public void execSQL(String sql, Object[] arguments) {
        try (PreparedStatement statement = prepare(sql)) {
            for (int i = 0; i < arguments.length; i++) statement.setObject(i + 1, arguments[i]);
            statement.execute();
        } catch (SQLException error) { throw new IllegalStateException(error); }
    }
    public int getVersion() { return (int) DatabaseUtils.longForQuery(this, "PRAGMA user_version", null); }
    public void setVersion(int version) { execSQL("PRAGMA user_version=" + version); }
    public void beginTransactionNonExclusive() { execSQL("BEGIN IMMEDIATE"); successful = false; }
    public void setTransactionSuccessful() { successful = true; }
    public void endTransaction() { execSQL(successful ? "COMMIT" : "ROLLBACK"); }
    @Override public void close() {
        try { connection.close(); } catch (SQLException error) { throw new IllegalStateException(error); }
    }
}
