package android.database.sqlite;

import android.database.DatabaseUtils;
import java.sql.*;

public final class SQLiteStatement implements AutoCloseable {
    private final PreparedStatement statement;
    private final SQLiteDatabase db;
    SQLiteStatement(SQLiteDatabase db, PreparedStatement statement) {
        this.db = db;
        this.statement = statement;
    }
    public void bindLong(int index, long value) {
        try { statement.setLong(index, value); } catch (SQLException error) { throw new IllegalStateException(error); }
    }
    public void bindString(int index, String value) {
        try { statement.setString(index, value); } catch (SQLException error) { throw new IllegalStateException(error); }
    }
    public void bindBlob(int index, byte[] value) {
        try { statement.setBytes(index, value); } catch (SQLException error) { throw new IllegalStateException(error); }
    }
    public void execute() {
        try { statement.execute(); } catch (SQLException error) { throw new IllegalStateException(error); }
    }
    public int executeUpdateDelete() {
        try { return statement.executeUpdate(); } catch (SQLException error) { throw new IllegalStateException(error); }
    }
    public long executeInsert() {
        return executeUpdateDelete() == 0 ? -1 : DatabaseUtils.longForQuery(db, "SELECT last_insert_rowid()", null);
    }
    @Override public void close() {
        try { statement.close(); } catch (SQLException error) { throw new IllegalStateException(error); }
    }
}
