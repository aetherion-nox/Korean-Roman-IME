package android.database;

import android.os.CancellationSignal;
import java.sql.*;

public final class Cursor implements AutoCloseable {
    private final PreparedStatement statement;
    private final ResultSet rows;
    private final CancellationSignal signal;
    private boolean started;
    public Cursor(PreparedStatement statement, ResultSet rows, CancellationSignal signal) {
        this.statement = statement;
        this.rows = rows;
        this.signal = signal;
    }
    public boolean moveToNext() {
        if (signal != null) signal.throwIfCanceled();
        started = true;
        try { return rows.next(); } catch (SQLException error) { throw new IllegalStateException(error); }
    }
    public boolean moveToFirst() {
        if (started) throw new IllegalStateException("Cursor is forward-only");
        return moveToNext();
    }
    public String getString(int column) {
        try { return rows.getString(column + 1); } catch (SQLException error) { throw new IllegalStateException(error); }
    }
    public byte[] getBlob(int column) {
        try { return rows.getBytes(column + 1); } catch (SQLException error) { throw new IllegalStateException(error); }
    }
    public long getLong(int column) {
        try { return rows.getLong(column + 1); } catch (SQLException error) { throw new IllegalStateException(error); }
    }
    public int getInt(int column) { return (int) getLong(column); }
    public boolean isNull(int column) {
        try { return rows.getObject(column + 1) == null; }
        catch (SQLException error) { throw new IllegalStateException(error); }
    }
    @Override public void close() {
        try (statement; rows) {} catch (SQLException error) { throw new IllegalStateException(error); }
    }
}
