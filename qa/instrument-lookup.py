"""Instrument the temporary benchmark checkout only."""
from pathlib import Path

d = Path("desktop/src/main/java/android/database")
cursor = d / "Cursor.java"
sql = d / "sqlite/SQLiteDatabase.java"
s = sql.read_text()
s = s.replace("        PreparedStatement statement = prepare(sql);\n        try {\n            if (arguments != null)\n                for (int i = 0; i < arguments.length; i++) statement.setString", "        long benchStartNs = System.nanoTime();\n        PreparedStatement statement = prepare(sql);\n        try {\n            if (arguments != null)\n                for (int i = 0; i < arguments.length; i++) statement.setString")
s = s.replace("return new Cursor(statement, statement.executeQuery(), signal);", """Cursor cursor = new Cursor(statement, statement.executeQuery(), signal);
            cursor.benchStartNs = benchStartNs;
            cursor.sql = sql;
            cursor.args = arguments;
            return cursor;""")
sql.write_text(s)
s = cursor.read_text().replace("    @Override public void close() {", """    public long benchStartNs;
    public String sql;
    public String[] args;
    public static String key;
    @Override public void close() {
        long us = (System.nanoTime() - benchStartNs)/1000;
        if (key != null && us >= 1000 && sql != null) {
            String p = args == null ? "" : String.join(" ", java.util.Arrays.copyOf(args, Math.min(4,args.length)));
            System.out.println("Profile " + key + " " + us + " us " + sql.substring(0,Math.min(sql.length(),95)) + " / " + p);
        }""")
cursor.write_text(s)
